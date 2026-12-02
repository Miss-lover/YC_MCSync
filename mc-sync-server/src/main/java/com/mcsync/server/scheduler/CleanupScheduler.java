package com.mcsync.server.scheduler;

import com.mcsync.server.service.TransferService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CleanupScheduler {

    private final TransferService transferService;

    public CleanupScheduler(TransferService transferService) {
        this.transferService = transferService;
    }

    @Scheduled(fixedRate = 600_000)
    public void runCleanup() {
        transferService.cleanupExpired();
    }
}
