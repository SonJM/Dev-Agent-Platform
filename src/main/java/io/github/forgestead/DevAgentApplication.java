package io.github.forgestead;

import io.github.forgestead.boot.Bootstrap;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

// DataSource 는 db/DbConfig 의 SqliteDatabase(writer·reader 둘)가 직접 만든다 — 자동 구성은 끈다
@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class})
@ConfigurationPropertiesScan
@EnableScheduling
public class DevAgentApplication {

    public static void main(String[] args) throws Exception {
        Bootstrap.prepare();          // .env 틀 · 메신저 없음 모드 · DB 파일 위치
        SpringApplication.run(DevAgentApplication.class, args);
    }
}
