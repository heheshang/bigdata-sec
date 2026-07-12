package com.bigdata.sec.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication(scanBasePackages = "com.bigdata.sec")
@EnableJpaRepositories(basePackages = "com.bigdata.sec.service.repository.jpa")
@EntityScan(basePackages = "com.bigdata.sec.service.entity")
@EnableAsync
public class SecApplication {
    public static void main(String[] args) {
        SpringApplication.run(SecApplication.class, args);
    }
}
