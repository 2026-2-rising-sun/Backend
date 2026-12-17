package com.shoppinglive.catalog.image;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.PathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * 상품 이미지를 내용 해시로 만든 키로 저장한다. 사진이 바뀌면 키도 바뀌므로 같은 키의 내용은 변하지 않는다. 이전 버전을 참조하는 주문이 있어 상품이 바뀌거나 삭제돼도
 * 파일을 지우지 않는다.
 */
@Component
@EnableConfigurationProperties(ProductImageProperties.class)
public class ProductImageStorage {
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{64}\\.(jpg|png)");

    private final Path root;
    private final String publicBaseUrl;

    /** 폴더를 쓸 수 없으면 업로드마다 실패하는 대신 기동을 멈춘다. */
    public ProductImageStorage(ProductImageProperties properties) {
        this.root = properties.dir().toAbsolutePath().normalize();
        this.publicBaseUrl = properties.publicBaseUrl().replaceAll("/+$", "");
        try {
            Files.createDirectories(root);
            Files.delete(Files.createTempFile(root, ".write-check-", ".tmp"));
        } catch (IOException e) {
            throw new IllegalStateException("이미지 저장 폴더를 쓸 수 없습니다: " + root, e);
        }
    }

    /**
     * 검증한 이미지를 저장하고 키를 반환한다.
     *
     * @throws BusinessException INVALID_REQUEST — 허용하지 않는 이미지
     */
    public String save(byte[] content, String contentType, String filename) {
        ImageFormat format = ImageValidator.validate(content, contentType, filename);
        String key = sha256(content) + "." + format.extension();
        Path target = root.resolve(key);
        if (Files.exists(target)) return key;
        Path temporary = null;
        try {
            // 중단돼도 키 이름의 반쪽 파일이 남지 않도록 다 쓴 뒤 이름을 바꾼다.
            temporary = Files.createTempFile(root, ".upload-", ".tmp");
            Files.write(temporary, content);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            return key;
        } catch (IOException e) {
            deleteQuietly(temporary, e);
            throw new ImageStorageException("이미지 파일 저장 실패: key=" + key, e);
        }
    }

    public Resource load(String key) {
        Path file = KEY.matcher(key).matches() ? root.resolve(key) : null;
        if (file == null || !Files.isRegularFile(file)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "이미지를 찾을 수 없습니다");
        }
        return new PathResource(file);
    }

    public String urlOf(String key) {
        return publicBaseUrl + "/" + key;
    }

    private static void deleteQuietly(Path temporary, IOException cause) {
        if (temporary == null) return;
        try {
            Files.deleteIfExists(temporary);
        } catch (IOException e) {
            cause.addSuppressed(e);
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
