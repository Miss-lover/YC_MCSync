package com.mcsync.ui;

import com.mcsync.config.BackupManager;
import com.mcsync.importer.EnvironmentImporter;
import com.mcsync.scanner.InstanceScanner;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class RestoreScreen extends Screen {
    private final Screen parent;
    private List<BackupManager.BackupSummary> backups = List.of();
    private Text statusMessage = Text.literal("最多保留最近 5 次导入前的环境备份").formatted(Formatting.GRAY);
    private boolean busy = false;

    public RestoreScreen(Screen parent) {
        super(Text.literal("YC_MCSync - 还原配置"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        Path gameDir = InstanceScanner.scanCurrentInstance().gameDir();
        this.backups = BackupManager.listRecentBackups(gameDir);
        int centerX = this.width / 2;

        if (backups.isEmpty()) {
            statusMessage = Text.literal("暂无可还原的备份记录").formatted(Formatting.YELLOW);
        } else {
            for (int i = 0; i < backups.size(); i++) {
                BackupManager.BackupSummary b = backups.get(i);
                int rowY = 44 + i * 28;
                ButtonWidget restoreBtn = ButtonWidget.builder(
                        Text.literal("还原"),
                        btn -> performRestore(b)
                ).position(centerX + 148, rowY).size(58, 20).build();
                restoreBtn.active = !busy;
                this.addDrawableChild(restoreBtn);
            }
        }

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("返回"),
                btn -> this.close()
        ).position(centerX - 60, this.height - 32).size(120, 20).build());
    }

    private void performRestore(BackupManager.BackupSummary summary) {
        if (busy) return;
        busy = true;
        statusMessage = Text.literal("正在还原备份，请稍候...").formatted(Formatting.YELLOW);
        Path gameDir = InstanceScanner.scanCurrentInstance().gameDir();

        CompletableFuture.runAsync(() -> {
            EnvironmentImporter.ImportResult res = BackupManager.restoreBackup(gameDir, summary);
            if (this.client != null) {
                this.client.execute(() -> {
                    if (res.success()) {
                        MutableText msg = Text.literal("还原完成 ").formatted(Formatting.GREEN)
                                .append(Text.literal("请重启游戏！").formatted(Formatting.RED, Formatting.BOLD))
                                .append(Text.literal(String.format("（恢复%d个、撤回新增%d个、失败%d个）",
                                        res.addedCount(), res.overwrittenCount(), res.failedCount())).formatted(Formatting.WHITE));
                        this.statusMessage = msg;
                    } else {
                        this.statusMessage = Text.literal(res.errorMessage()).formatted(Formatting.RED);
                    }
                    this.busy = false;
                });
            }
        });
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int centerX = this.width / 2;
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, centerX, 14, 0xFFFFFFFF);

        for (int i = 0; i < backups.size(); i++) {
            BackupManager.BackupMeta m = backups.get(i).meta();
            int rowY = 44 + i * 28;
            context.fill(centerX - 210, rowY - 2, centerX + 212, rowY + 22, 0x66141A24);

            String line = String.format("%s  %d个模组、%d个资源包、%d个光影包、%d个系统配置",
                    m.createdAt != null ? m.createdAt : "未知时间",
                    m.modCount, m.resourcePackCount, m.shaderPackCount, m.configCount);
            context.drawTextWithShadow(this.textRenderer, line, centerX - 204, rowY + 6, 0xFFEAEAEA);
        }

        context.drawCenteredTextWithShadow(this.textRenderer, statusMessage, centerX, this.height - 52, 0xFFFFFFFF);
    }

    @Override
    public void close() {
        if (this.client != null) {
            this.client.setScreen(this.parent);
        }
    }
}
