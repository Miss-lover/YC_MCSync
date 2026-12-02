package com.mcsync.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class McSyncServerApplication {
    public static void main(String[] args) {
        SpringApplication.run(McSyncServerApplication.class, args);
    }
}
