package com.shoppinglive.commercecore.coupon.claim;

import com.shoppinglive.commercecore.coupon.claim.CouponClaimMetrics.Result;
import com.shoppinglive.commercecore.coupon.entity.CouponDefinition;
import com.shoppinglive.commercecore.coupon.exception.CouponNotClaimableException;
import com.shoppinglive.commercecore.coupon.repository.CouponDefinitionRepository;
import com.shoppinglive.commercecore.coupon.service.CouponClaimService;
import io.lettuce.core.Consumer;
import io.lettuce.core.Limit;
import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XAutoClaimArgs;
import io.lettuce.core.XGroupCreateArgs;
import io.lettuce.core.XPendingArgs;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.XReadArgs.StreamOffset;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 쿠폰 신청 스트림을 읽어 발급한다. 앱마다 스레드 1개가 {@code XREADGROUP}으로 읽고, {@link CouponClaimService#claim}이 커밋된 뒤에
 * {@code XACK}한다.
 *
 * <p>처리하지 못한 메시지는 ACK하지 않고 PEL에 남긴다. 같은 쿠폰의 뒤 메시지는 계속 읽는다. PEL에 오래 남은 메시지는 예약 작업이 {@code
 * XAUTOCLAIM}으로 회수해 다시 처리하고, 전달 횟수가 한도를 넘으면 dead 스트림으로 옮긴다. 같은 메시지가 두 번 처리돼도 {@code claim}이 기존 쿠폰을
 * 돌려주므로 중복 발급하지 않는다.
 */
@Component
public class CouponClaimStreamWorker implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(CouponClaimStreamWorker.class);
    private static final int READ_COUNT = 10;
    private static final Duration RETRY_DELAY = Duration.ofMillis(500);

    private final CouponClaimService couponClaimService;
    private final CouponDefinitionRepository couponDefinitionRepository;
    private final CouponClaimStreamProperties properties;
    private final CouponClaimMetrics metrics;
    private final LettuceConnectionFactory connectionFactory;
    private final Consumer<String> consumer;

    // 블로킹 읽기는 다른 명령을 막으므로 워커 스레드 전용 연결을 따로 둔다.
    private volatile StatefulRedisConnection<String, String> commandConnection;
    private volatile StatefulRedisConnection<String, String> blockingConnection;
    private volatile boolean running;
    private Thread thread;

    public CouponClaimStreamWorker(
            CouponClaimService couponClaimService,
            CouponDefinitionRepository couponDefinitionRepository,
            CouponClaimStreamProperties properties,
            CouponClaimMetrics metrics,
            LettuceConnectionFactory connectionFactory) {
        this.couponClaimService = couponClaimService;
        this.couponDefinitionRepository = couponDefinitionRepository;
        this.properties = properties;
        this.metrics = metrics;
        this.connectionFactory = connectionFactory;
        consumer = Consumer.from(properties.group(), properties.consumer());
    }

    @Override
    public boolean isAutoStartup() {
        return properties.workerEnabled();
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        thread = Thread.ofPlatform().name("coupon-claim-worker").start(this::consume);
    }

    /** 읽고 있던 배치를 끝낼 때까지 기다린다. 끝내지 못한 메시지는 PEL에 남아 다음 시작이나 회수 때 처리된다. */
    @Override
    public synchronized void stop() {
        running = false;
        if (thread != null) {
            try {
                thread.join(properties.readBlock().plusSeconds(10).toMillis());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            thread = null;
        }
        closeConnections();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void consume() {
        boolean prepared = false;
        while (running) {
            try {
                if (!prepared) {
                    createGroupIfMissing();
                    processOwnPending();
                    prepared = true;
                }
                processNew(properties.readBlock());
            } catch (RuntimeException failure) {
                // Redis가 잠시 끊겼거나 스트림이 지워져 그룹이 없어졌을 수 있으니 다시 준비한다.
                prepared = false;
                log.warn("쿠폰 신청 스트림을 읽지 못했습니다: {}", failure.getMessage());
                pause();
            }
        }
    }

    /** 그룹이 없으면 스트림과 함께 만든다. 이미 있으면 그대로 둔다. */
    void createGroupIfMissing() {
        try {
            commands()
                    .xgroupCreate(
                            StreamOffset.from(properties.stream(), "0"),
                            properties.group(),
                            XGroupCreateArgs.Builder.mkstream());
        } catch (RedisCommandExecutionException existing) {
            if (existing.getMessage() == null || !existing.getMessage().startsWith("BUSYGROUP")) {
                throw existing;
            }
        }
    }

    /** 지난 실행에서 읽고 ACK하지 못한 자기 메시지를 먼저 처리한다. */
    void processOwnPending() {
        String after = "0";
        while (true) {
            List<StreamMessage<String, String>> messages =
                    commands()
                            .xreadgroup(
                                    consumer,
                                    XReadArgs.Builder.count(READ_COUNT),
                                    StreamOffset.from(properties.stream(), after));
            if (messages.isEmpty()) {
                return;
            }
            for (StreamMessage<String, String> message : messages) {
                process(message);
                after = message.getId();
            }
        }
    }

    /** 새 메시지를 한 번 읽어 처리하고 처리한 수를 돌려준다. 없으면 {@code block}만큼 기다린다. */
    int processNew(Duration block) {
        List<StreamMessage<String, String>> messages =
                blockingCommands()
                        .xreadgroup(
                                consumer,
                                XReadArgs.Builder.count(READ_COUNT).block(block),
                                StreamOffset.lastConsumed(properties.stream()));
        for (StreamMessage<String, String> message : messages) {
            process(message);
        }
        return messages.size();
    }

    @Scheduled(
            fixedDelayString = "${commercecore.coupon.claim-stream.reclaim-interval}",
            initialDelayString = "${commercecore.coupon.claim-stream.reclaim-interval}")
    void reclaimOnSchedule() {
        if (!running) {
            return;
        }
        try {
            reclaimStalled();
            sampleBacklog();
        } catch (RedisException failure) {
            metrics.backlogUnknown();
            log.warn("멈춘 쿠폰 신청을 회수하지 못했습니다: {}", failure.getMessage());
        }
    }

    /**
     * {@code reclaim-idle}보다 오래 ACK되지 않은 메시지를 이 소비자로 가져와 처리한다. 회수로 전달 횟수가 하나 늘고, 한도를 넘은 메시지는 처리하지
     * 않고 dead 스트림으로 옮긴다.
     */
    void reclaimStalled() {
        String cursor = "0-0";
        do {
            var claimed =
                    commands()
                            .xautoclaim(
                                    properties.stream(),
                                    new XAutoClaimArgs<String>()
                                            .consumer(consumer)
                                            .minIdleTime(properties.reclaimIdle())
                                            .startId(cursor)
                                            .count(READ_COUNT));
            for (StreamMessage<String, String> message : claimed.getMessages()) {
                if (deliveryCount(message.getId()) > properties.maxDeliveries()) {
                    moveToDead(message);
                } else {
                    process(message);
                }
            }
            cursor = claimed.getId();
        } while (!"0-0".equals(cursor));
    }

    void sampleBacklog() {
        RedisCommands<String, String> redis = commands();
        metrics.backlog(
                redis.xlen(properties.stream()),
                redis.xpending(properties.stream(), properties.group()).getCount());
    }

    private void process(StreamMessage<String, String> message) {
        CouponClaimRequest request;
        Result result;
        try {
            request = CouponClaimRequest.fromStreamFields(message.getBody());
            result = claim(request);
        } catch (RuntimeException failure) {
            // ACK하지 않는다. 회수 작업이 다시 시도하고, 계속 실패하면 dead 스트림으로 옮긴다.
            log.warn("쿠폰 신청을 처리하지 못했습니다. id={}: {}", message.getId(), failure.toString());
            return;
        }
        // ACK 전에 센다. ACK에 실패해 다시 처리되면 그때는 already_issued로 세므로 발급 수가 빠지지 않는다.
        metrics.processed(request, result);
        acknowledge(message.getId());
    }

    private Result claim(CouponClaimRequest request) {
        try {
            return couponClaimService.claim(request.memberId(), request.couponId()).created()
                    ? Result.ISSUED
                    : Result.ALREADY_ISSUED;
        } catch (CouponNotClaimableException notClaimable) {
            // 발급 트랜잭션은 이미 롤백됐다. 잠금 없이 다시 읽어 소진과 기간 종료를 나눈다.
            boolean soldOut =
                    couponDefinitionRepository
                            .findById(request.couponId())
                            .map(CouponDefinition::isSoldOut)
                            .orElse(false);
            return soldOut ? Result.SOLD_OUT : Result.ENDED;
        }
    }

    private long deliveryCount(String messageId) {
        return commands()
                .xpending(
                        properties.stream(),
                        XPendingArgs.Builder.xpending(
                                properties.group(),
                                Range.create(messageId, messageId),
                                Limit.from(1)))
                .stream()
                .findFirst()
                .map(pending -> pending.getRedeliveryCount())
                .orElse(0L);
    }

    private void moveToDead(StreamMessage<String, String> message) {
        var fields = new HashMap<>(message.getBody());
        fields.put("streamId", message.getId());
        commands().xadd(properties.deadStream(), fields);
        try {
            metrics.processed(
                    CouponClaimRequest.fromStreamFields(message.getBody()), Result.FAILED);
        } catch (RuntimeException unreadable) {
            metrics.failedUnreadable();
        }
        acknowledge(message.getId());
        log.warn(
                "쿠폰 신청을 {}회 넘게 처리하지 못해 dead 스트림으로 옮겼습니다. id={}",
                properties.maxDeliveries(),
                message.getId());
    }

    // 처리한 메시지를 지워 XLEN이 미처리와 처리 중 메시지 수가 되게 한다.
    private void acknowledge(String messageId) {
        RedisCommands<String, String> redis = commands();
        if (redis.xack(properties.stream(), properties.group(), messageId) == 1) {
            redis.xdel(properties.stream(), messageId);
        }
    }

    private RedisCommands<String, String> commands() {
        if (commandConnection == null) {
            synchronized (this) {
                if (commandConnection == null) {
                    commandConnection = connect(properties.readBlock());
                }
            }
        }
        return commandConnection.sync();
    }

    private RedisCommands<String, String> blockingCommands() {
        if (blockingConnection == null) {
            blockingConnection = connect(properties.readBlock());
        }
        return blockingConnection.sync();
    }

    // Spring이 만든 Lettuce 클라이언트와 주소를 쓴다. 블로킹 읽기가 끊기지 않도록 명령 시간 초과를 읽기 대기보다 길게 둔다.
    private StatefulRedisConnection<String, String> connect(Duration readBlock) {
        RedisStandaloneConfiguration standalone = connectionFactory.getStandaloneConfiguration();
        RedisURI.Builder uri =
                RedisURI.builder()
                        .withHost(standalone.getHostName())
                        .withPort(standalone.getPort())
                        .withDatabase(standalone.getDatabase())
                        .withTimeout(readBlock.plusSeconds(1));
        standalone
                .getPassword()
                .map(String::valueOf)
                .ifPresent(
                        password ->
                                uri.withAuthentication(
                                        standalone.getUsername() == null
                                                ? "default"
                                                : standalone.getUsername(),
                                        password));
        return ((RedisClient) connectionFactory.getRequiredNativeClient()).connect(uri.build());
    }

    private synchronized void closeConnections() {
        if (blockingConnection != null) {
            blockingConnection.close();
            blockingConnection = null;
        }
        if (commandConnection != null) {
            commandConnection.close();
            commandConnection = null;
        }
    }

    private void pause() {
        try {
            Thread.sleep(RETRY_DELAY);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }
}
