package com.shoppinglive.analytics;

import com.shoppinglive.common.local.LocalApplication;
import com.shoppinglive.common.security.AuthenticationConfiguration;
import com.shoppinglive.common.web.WebConfiguration;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Import;

/** common-module이 JPA를 함께 가져오지만 이 서비스에는 DB가 없다. DataSource를 만들지 않으면 JPA 구성도 켜지지 않는다. */
@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
@Import({WebConfiguration.class, AuthenticationConfiguration.class})
public class AnalyticsServiceApplication {

    public static void main(String[] args) {
        LocalApplication.run(AnalyticsServiceApplication.class, args);
    }
}
