package com.shoppinglive.commercecore;

import com.shoppinglive.common.outbox.OutboxConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@Import(OutboxConfiguration.class)
public class CommerceCoreServiceApplication {
    public static void main(final String[] args) {
        SpringApplication.run(CommerceCoreServiceApplication.class, args);
    }
}
