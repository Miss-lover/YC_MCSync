package com.mcsync.ui;

import com.mcsync.config.ModConfig;
import com.mcsync.config.YcStorage;
import com.mcsync.network.ApiClient;
import com.mcsync.scanner.FileScanner;
import com.mcsync.scanner.InstanceScanner;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;

public class MainScreen extends Screen {
    private static final Identifier MOD_ICON = Identifier.of("mc-sync", "icon.png");
    private static final DateTimeFormatter RESET_FMT =
            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    private static final int EXPORT_COLOR = 0xFF44AAFF;
    private static final int IMPORT_COLOR = 0xFF55DD88;

    private final Screen parent;
    private InstanceScanner.InstanceInfo info;
    private Text envSummaryText = Text.literal("正在统计当前客户端环境...").formatted(Formatting.GRAY);

    private ButtonWidget exportBtn;
    private ButtonWidget importBtn;
    private boolean checkingNet = true;
    private boolean online = false;
    private ApiClient.QuotaStatusResponse quotaStatus;

    public MainScreen(Screen parent) {
        super(Text.literal("YC_MCSync - 游戏环境迁移"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        this.info = InstanceScanner.scanCurrentInstance();
        int centerX = this.width / 2;
        boolean compact = this.height < 295;
        int startY = compact ? 176 : Math.max(186, this.height / 2 + 12);
        int step = compact ? 22 : 25;

        this.exportBtn = this.addDrawableChild(ButtonWidget.builder(
                Text.literal("将当前配置导出"),
                btn -> this.client.setScreen(new ExportScreen(this))
        ).position(centerX - 115, startY).size(230, 20).build());
        this.exportBtn.active = online;

        this.importBtn = this.addDrawableChild(ButtonWidget.builder(
                Text.literal("使用迁移码导入"),
                btn -> this.client.setScreen(new ImportScreen(this))
        ).position(centerX - 115, startY + step).size(230, 20).build());
        this.importBtn.active = online;

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("打开 YC_MCSync 文件夹"),
                btn -> {
                    try {
                        YcStorage.ensureRootExists(info.gameDir());
                        Path root = YcStorage.rootDir(info.gameDir());
                        Util.getOperatingSystem().open(root.toFile());
                    } catch (Exception ignored) {
                    }
                }
        ).position(centerX - 115, startY + step * 2).size(230, 20).build());

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("返回"),
                btn -> this.close()
        ).position(centerX - 115, startY + step * 3 + (compact ? 2 : 6)).size(230, 20).build());

        loadEnvironmentSummary();
        checkNetworkAndQuota();
    }

    private void checkNetworkAndQuota() {
        checkingNet = true;
        CompletableFuture.runAsync(() -> {
            String serverUrl = ModConfig.getServerUrl();
            boolean ok = ApiClient.checkHealth(serverUrl);
            ApiClient.QuotaStatusResponse qs = null;
            if (ok) {
                try {
                    qs = ApiClient.fetchQuota(serverUrl);
                } catch (Exception ignored) {
                }
            }
            final boolean finalOk = ok;
            final ApiClient.QuotaStatusResponse finalQs = qs;
            if (this.client != null) {
                this.client.execute(() -> {
                    this.checkingNet = false;
                    this.online = finalOk;
                    this.quotaStatus = finalQs;
                    if (this.exportBtn != null) this.exportBtn.active = finalOk;
                    if (this.importBtn != null) this.importBtn.active = finalOk;
                });
            }
        });
    }

    private void loadEnvironmentSummary() {
        Path gameDir = info.gameDir();
        CompletableFuture.runAsync(() -> {
            try {
                FileScanner.ScanResult scan = FileScanner.scanEnvironment(gameDir);
                int modCount = (int) scan.mods().stream().filter(FileScanner.ModItem::valid).count();
                int rpCount = (int) scan.resourcePacks().stream().filter(FileScanner.PackItem::valid).count();
                int spCount = (int) scan.shaderPacks().stream().filter(FileScanner.PackItem::valid).count();
                int cfgCount = (int) scan.configs().stream().filter(c -> !c.optional()).count();

                long cfgBytes = scan.configs().stream()
                        .filter(c -> !c.optional() && !c.oversized())
                        .mapToLong(FileScanner.ConfigEntry::totalBytes)
                        .sum();
                long totalBytes = scan.validModsTotalBytes()
                        + scan.validResourcePacksTotalBytes()
                        + scan.validShaderPacksTotalBytes()
                        + cfgBytes;

                MutableText summary = Text.literal("模组 ").styled(s -> s.withColor(0xFFCC44))
                        .append(Text.literal(modCount + " ").formatted(Formatting.WHITE))
                        .append(Text.literal("· ").formatted(Formatting.DARK_GRAY))
                        .append(Text.literal("资源包 ").styled(s -> s.withColor(0x55AAFF)))
                        .append(Text.literal(rpCount + " ").formatted(Formatting.WHITE))
                        .append(Text.literal("· ").formatted(Formatting.DARK_GRAY))
                        .append(Text.literal("光影 ").styled(s -> s.withColor(0x55FF88)))
                        .append(Text.literal(spCount + " ").formatted(Formatting.WHITE))
                        .append(Text.literal("· ").formatted(Formatting.DARK_GRAY))
                        .append(Text.literal("系统配置 ").formatted(Formatting.WHITE))
                        .append(Text.literal(cfgCount + "  ").formatted(Formatting.WHITE))
                        .append(Text.literal("|  共 " + formatSize(totalBytes)).formatted(Formatting.GRAY));

                if (this.client != null) {
                    this.client.execute(() -> this.envSummaryText = summary);
                }
            } catch (Exception e) {
                if (this.client != null) {
                    this.client.execute(() -> this.envSummaryText = Text.literal("环境统计失败").formatted(Formatting.RED));
                }
            }
        });
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int centerX = this.width / 2;

        context.drawTexture(RenderPipelines.GUI_TEXTURED, MOD_ICON, centerX - 20, 8, 0, 0, 40, 40, 40, 40);
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, centerX, 50, 0xFFFFFFFF);

        if (info != null) {
            context.drawCenteredTextWithShadow(
                    this.textRenderer,
                    Text.literal("当前环境: MC " + info.mcVersion() + "  |  Fabric " + info.loaderVersion()),
                    centerX, 62, 0xFFAAAAAA
            );
        }

        context.drawCenteredTextWithShadow(this.textRenderer, envSummaryText, centerX, 74, 0xFFFFFFFF);

        int yBase = 88;
        // Export group (6h + 24h)
        renderQuotaGroup(context, centerX, yBase, "导出额度", EXPORT_COLOR,
                quotaStatus != null ? quotaStatus.upload6h() : null, 100,
                quotaStatus != null ? quotaStatus.upload24h() : null, 300);

        // Larger gap between Export group and Import group
        renderQuotaGroup(context, centerX, yBase + 48, "导入额度", IMPORT_COLOR,
                quotaStatus != null ? quotaStatus.download6h() : null, 200,
                quotaStatus != null ? quotaStatus.download24h() : null, 500);

        // Offline hover tooltip on disabled buttons
        if (!checkingNet && !online) {
            if ((exportBtn != null && exportBtn.isMouseOver(mouseX, mouseY))
                    || (importBtn != null && importBtn.isMouseOver(mouseX, mouseY))) {
                context.drawTooltip(this.textRenderer, Text.literal("未连接互联网!"), mouseX, mouseY);
            }
        }
    }

    private void renderQuotaGroup(
            DrawContext context,
            int centerX,
            int yTop,
            String groupTitle,
            int themeColor,
            ApiClient.QuotaWindowDto w6h,
            int limit6hMb,
            ApiClient.QuotaWindowDto w24h,
            int limit24hMb
    ) {
        // Two bars span: row1 bar (yTop + 10..16) + gap (4px) + row2 bar (yTop + 30..36) => 26px bar-to-bar span
        // Scale bold title so its height matches the two-bar span (~26px)
        float titleScale = 2.85f;
        Text boldTitle = Text.literal(groupTitle).formatted(Formatting.BOLD);
        int rawTitleW = this.textRenderer.getWidth(boldTitle);
        int scaledTitleW = Math.round(rawTitleW * titleScale);

        int titleGap = 10;
        int barW = 176;
        int pctColW = 30;
        int totalGroupW = scaledTitleW + titleGap + barW + pctColW;

        int groupX = centerX - totalGroupW / 2;
        int barsX = groupX + scaledTitleW + titleGap;

        // Draw big bold title centered vertically beside the two-bar span (yTop + 10 to yTop + 36)
        float titleY = yTop + 10f + (26f - this.textRenderer.fontHeight * titleScale) / 2f;
        context.getMatrices().pushMatrix();
        context.getMatrices().translate((float) groupX, titleY);
        context.getMatrices().scale(titleScale, titleScale);
        context.drawTextWithShadow(this.textRenderer, boldTitle, 0, 0, themeColor);
        context.getMatrices().popMatrix();

        // Draw 6h bar and 24h bar (all italic)
        renderQuotaRow(context, barsX, yTop, barW, "6h", themeColor, w6h, limit6hMb);
        renderQuotaRow(context, barsX, yTop + 20, barW, "24h", themeColor, w24h, limit24hMb);
    }

    private void renderQuotaRow(
            DrawContext context,
            int x,
            int y,
            int barW,
            String periodLabel,
            int themeColor,
            ApiClient.QuotaWindowDto w,
            int defaultLimitMb
    ) {
        long limitBytes = (w != null && w.limitBytes() > 0) ? w.limitBytes() : (defaultLimitMb * 1024L * 1024L);
        long usedBytes = w != null ? Math.max(0L, w.usedBytes()) : 0L;
        long remainBytes = Math.max(0L, limitBytes - usedBytes);
        int pct = Math.min(100, (int) Math.round((usedBytes * 100.0) / limitBytes));

        double remainMb = remainBytes / (1024.0 * 1024.0);
        double limitMb = limitBytes / (1024.0 * 1024.0);
        String remainStr = Math.abs(remainMb - Math.round(remainMb)) < 0.05
                ? String.format("%.0fMB/%.0fMB", remainMb, limitMb)
                : String.format("%.1fMB/%.0fMB", remainMb, limitMb);

        // Top-left (italic): 6h (100MB/100MB)
        Text leftText = Text.literal(periodLabel + " (" + remainStr + ")").formatted(Formatting.ITALIC);
        context.drawTextWithShadow(this.textRenderer, leftText, x, y, 0xFFCCCCCC);

        // Top-right (italic muted): XX:XX刷新
        String resetStr;
        if (!checkingNet && !online) {
            resetStr = "未连接";
        } else if (checkingNet) {
            resetStr = "检测中";
        } else {
            String r = formatResetTime(w);
            resetStr = r.isEmpty() ? "未使用" : r + "刷新";
        }
        Text resetText = Text.literal(resetStr).formatted(Formatting.ITALIC);
        int rightTextW = this.textRenderer.getWidth(resetText);
        context.drawTextWithShadow(this.textRenderer, resetText, x + barW - rightTextW, y, 0xFF777777);

        // Progress bar + parallel italic percentage on the right
        int barY = y + 10;
        context.fill(x, barY, x + barW, barY + 6, 0xAA222222);
        int fillW = Math.round(barW * (pct / 100f));
        if (fillW > 0) {
            int fillColor = pct >= 90 ? 0xFFFF5555 : themeColor;
            context.fill(x, barY, x + fillW, barY + 6, fillColor);
        }

        Text pctText = Text.literal(pct + "%").formatted(Formatting.ITALIC);
        int pctColor = pct >= 90 ? 0xFFFF5555 : 0xFFEAEAEA;
        context.drawTextWithShadow(this.textRenderer, pctText, x + barW + 5, barY - 1, pctColor);
    }

    private static String formatResetTime(ApiClient.QuotaWindowDto w) {
        if (w == null || w.resetAt() == null || w.resetAt().isBlank()) return "";
        try {
            return RESET_FMT.format(Instant.parse(w.resetAt()));
        } catch (Exception ignored) {
            return "";
        }
    }

    @Override
    public void close() {
        if (this.client != null) {
            this.client.setScreen(this.parent);
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
    }
}
