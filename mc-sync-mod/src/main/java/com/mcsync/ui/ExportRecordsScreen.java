package com.mcsync.ui;

import com.mcsync.config.ExportRecordStore;
import com.mcsync.scanner.InstanceScanner;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

public class ExportRecordsScreen extends Screen {
    private static final DateTimeFormatter DISPLAY_TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH:mm").withZone(ZoneId.systemDefault());

    private final Screen parent;
    private List<ExportRecordStore.ExportRecord> records = List.of();
    private String statusText = "";
    private int page = 0;
    private static final int PAGE_SIZE = 5;

    public ExportRecordsScreen(Screen parent) {
        super(Text.literal("YC_MCSync - 导出记录"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        Path gameDir = InstanceScanner.scanCurrentInstance().gameDir();
        this.records = ExportRecordStore.loadValidRecords(gameDir);
        int centerX = this.width / 2;

        if (records.isEmpty()) {
            statusText = "暂无有效的导出记录（24小时过期后会自动清理）";
        } else {
            int start = page * PAGE_SIZE;
            int end = Math.min(records.size(), start + PAGE_SIZE);
            for (int i = start; i < end; i++) {
                ExportRecordStore.ExportRecord rec = records.get(i);
                int rowIndex = i - start;
                int rowY = 44 + rowIndex * 28;

                this.addDrawableChild(ButtonWidget.builder(
                        Text.literal("查看配置列表"),
                        btn -> this.client.setScreen(new ManifestPreviewScreen(this, rec))
                ).position(centerX + 42, rowY).size(86, 20).build());

                this.addDrawableChild(ButtonWidget.builder(
                        Text.literal("复制迁移码"),
                        btn -> {
                            if (this.client != null) {
                                this.client.keyboard.setClipboard(rec.code);
                                this.statusText = "已复制迁移码: " + rec.code;
                            }
                        }
                ).position(centerX + 132, rowY).size(78, 20).build());
            }

            if (records.size() > PAGE_SIZE) {
                ButtonWidget prevBtn = ButtonWidget.builder(Text.literal("上一页"), btn -> {
                    page = Math.max(0, page - 1);
                    this.clearAndInit();
                }).position(centerX - 160, this.height - 32).size(60, 20).build();
                prevBtn.active = page > 0;
                this.addDrawableChild(prevBtn);

                ButtonWidget nextBtn = ButtonWidget.builder(Text.literal("下一页"), btn -> {
                    if ((page + 1) * PAGE_SIZE < records.size()) {
                        page++;
                        this.clearAndInit();
                    }
                }).position(centerX - 94, this.height - 32).size(60, 20).build();
                nextBtn.active = (page + 1) * PAGE_SIZE < records.size();
                this.addDrawableChild(nextBtn);
            }
        }

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("返回"),
                btn -> this.close()
        ).position(centerX + 40, this.height - 32).size(120, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int centerX = this.width / 2;
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, centerX, 14, 0xFFFFFFFF);

        int start = page * PAGE_SIZE;
        int end = Math.min(records.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            ExportRecordStore.ExportRecord rec = records.get(i);
            int rowIndex = i - start;
            int rowY = 44 + rowIndex * 28;

            context.fill(centerX - 210, rowY - 2, centerX + 214, rowY + 22, 0x66141A24);

            String timeStr = formatTime(rec.createdAt);
            String expireStr = formatRemaining(rec.expiresAt);
            String label = rec.mcVersion + "  " + timeStr + "  " + expireStr;
            context.drawTextWithShadow(this.textRenderer, label, centerX - 204, rowY + 6, 0xFFEAEAEA);
        }

        if (!statusText.isEmpty()) {
            context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(statusText), centerX, this.height - 52, 0xFF55FF55);
        }
    }

    private static String formatTime(String iso) {
        try {
            return DISPLAY_TS.format(Instant.parse(iso));
        } catch (Exception e) {
            return "未知时间";
        }
    }

    private static String formatRemaining(String expiresIso) {
        try {
            long hours = Duration.between(Instant.now(), Instant.parse(expiresIso)).toHours();
            if (hours <= 0) return "即将失效";
            return hours + "小时后失效";
        } catch (Exception e) {
            return "24小时内有效";
        }
    }

    @Override
    public void close() {
        if (this.client != null) {
            this.client.setScreen(this.parent);
        }
    }
}
