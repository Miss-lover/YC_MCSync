package com.mcsync.ui;

import com.mcsync.config.ModConfig;
import com.mcsync.config.YcStorage;
import com.mcsync.importer.EnvironmentImporter;
import com.mcsync.network.ApiClient;
import com.mcsync.scanner.FileScanner;
import com.mcsync.scanner.InstanceScanner;
import com.mcsync.validator.HashValidator;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

public class ImportScreen extends Screen {
    private static final int DIRECT_GREEN = 0xFF55FF55;

    private final Screen parent;
    private final ColumnPanel columnPanel = new ColumnPanel();

    private TextFieldWidget codeField;
    private ButtonWidget lookupBtn;
    private ButtonWidget confirmBtn;
    private ButtonWidget restoreBtn;

    private ApiClient.TransferInfo pendingInfo;
    private Text statusMessage = Text.literal("请输入 8 位迁移码，点击【导入】预览即将新增/更新的文件").formatted(Formatting.GRAY);
    private float progress = 0f;
    private boolean showProgress = false;
    private boolean busy = false;

    public ImportScreen(Screen parent) {
        super(Text.literal("YC_MCSync - 使用迁移码导入"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;

        this.codeField = new TextFieldWidget(
                this.textRenderer,
                centerX - 130,
                28,
                160,
                20,
                Text.literal("迁移码")
        );
        this.codeField.setMaxLength(16);
        this.addDrawableChild(this.codeField);

        this.lookupBtn = this.addDrawableChild(ButtonWidget.builder(
                Text.literal("导入"),
                btn -> fetchManifestPreview()
        ).position(centerX + 36, 28).size(94, 20).build());

        this.confirmBtn = this.addDrawableChild(ButtonWidget.builder(
                Text.literal("确认导入"),
                btn -> executeConfirmedImport()
        ).position(centerX - 165, this.height - 32).size(135, 20).build());
        this.confirmBtn.active = (pendingInfo != null && !busy);

        this.restoreBtn = this.addDrawableChild(ButtonWidget.builder(
                Text.literal("还原配置"),
                btn -> this.client.setScreen(new RestoreScreen(this))
        ).position(centerX - 24, this.height - 32).size(90, 20).build());
        this.restoreBtn.active = !busy;

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("返回"),
                btn -> this.close()
        ).position(centerX + 72, this.height - 32).size(92, 20).build());
    }

    private void fetchManifestPreview() {
        if (busy) return;
        String code = codeField.getText().trim();
        if (code.isEmpty()) {
            statusMessage = Text.literal("请先输入 8 位迁移码").formatted(Formatting.RED);
            return;
        }

        busy = true;
        lookupBtn.active = false;
        confirmBtn.active = false;
        restoreBtn.active = false;
        pendingInfo = null;
        showProgress = false;
        statusMessage = Text.literal("正在获取迁移包清单并比对本地文件...").formatted(Formatting.YELLOW);

        CompletableFuture.runAsync(() -> {
            try {
                String serverUrl = ModConfig.getServerUrl();
                InstanceScanner.InstanceInfo current = InstanceScanner.scanCurrentInstance();

                ApiClient.TransferInfo info = ApiClient.lookupCode(serverUrl, code);

                if (!current.mcVersion().equals(info.mcVersion())) {
                    throw new IllegalStateException("不适配的版本！配置版本为 " + info.mcVersion() + " 当前版本为 " + current.mcVersion());
                }
                if (!current.loaderType().equalsIgnoreCase(info.loaderType())) {
                    throw new IllegalStateException("不适配的加载器！配置为 " + info.loaderType() + " 当前为 " + current.loaderType());
                }

                Path gameDir = current.gameDir();
                ColumnPanel.Box modsBox = columnPanel.getBox(0);
                ColumnPanel.Box rpBox = columnPanel.getBox(1);
                ColumnPanel.Box spBox = columnPanel.getBox(2);
                ColumnPanel.Box cfgBox = columnPanel.getBox(3);

                int newCount = 0;
                int overwriteCount = 0;
                int skippedSameCount = 0;
                long relayConsumeBytes = 0L;

                List<ApiClient.FileEntryDto> entries = info.entries() != null ? info.entries() : List.of();

                synchronized (columnPanel) {
                    columnPanel.clearAll();
                    Set<String> seenRp = new LinkedHashSet<>();
                    Set<String> seenSp = new LinkedHashSet<>();
                    Set<String> seenCfg = new LinkedHashSet<>();

                    for (ApiClient.FileEntryDto e : entries) {
                        String rel = e.path();
                        Path localTarget = gameDir.resolve(rel);
                        boolean exists = Files.isRegularFile(localTarget);
                        boolean sameHash = false;
                        boolean isDirect = e.publicUrl() != null && !e.publicUrl().isBlank();

                        if (exists && e.blob() && e.sha256() != null && !e.sha256().isBlank()) {
                            try {
                                sameHash = Files.size(localTarget) == e.size()
                                        && HashValidator.sha256Hex(localTarget).equalsIgnoreCase(e.sha256());
                            } catch (Exception ignored) {
                            }
                        }

                        if (sameHash) {
                            skippedSameCount++;
                        } else {
                            if (exists) overwriteCount++; else newCount++;
                            if (!isDirect) {
                                relayConsumeBytes += Math.max(0L, e.size());
                            }
                        }

                        String prefix = sameHash ? "=跳过" : (exists ? "~覆盖" : "+新增");
                        String rightText = e.size() > 0 ? prefix + " " + formatSize(e.size()) : prefix;
                        int rightColor = sameHash
                                ? 0xFF88AAFF
                                : (isDirect ? DIRECT_GREEN : (exists ? 0xFFFFCC44 : 0xFF9AA4B2));
                        String directTip = isDirect ? "Modrinth 公开直链（不消耗导入额度）" : null;

                        if (rel.startsWith("mods/")) {
                            modsBox.items.add(new ColumnPanel.EntryItem(
                                    rel.substring("mods/".length()), 0xFFEAEAEA, rightText, rightColor,
                                    exists ? localTarget : null, 0xFFD4A024, directTip,
                                    false, null, true, false, false
                            ));
                        } else if (rel.startsWith("resourcepacks/")) {
                            String sub = rel.substring("resourcepacks/".length());
                            int slash = sub.indexOf('/');
                            String packName = slash > 0 ? sub.substring(0, slash) : sub;
                            if (seenRp.add(packName)) {
                                Path packPath = gameDir.resolve("resourcepacks").resolve(packName);
                                rpBox.items.add(new ColumnPanel.EntryItem(
                                        packName, 0xFFEAEAEA, rightText, rightColor,
                                        Files.exists(packPath) ? packPath : null, 0xFF3A7BD5, directTip,
                                        false, null, true, false, false
                                ));
                            }
                        } else if (rel.startsWith("shaderpacks/")) {
                            String sub = rel.substring("shaderpacks/".length());
                            int slash = sub.indexOf('/');
                            String packName = slash > 0 ? sub.substring(0, slash) : sub;
                            if (seenSp.add(packName)) {
                                Path packPath = gameDir.resolve("shaderpacks").resolve(packName);
                                spBox.items.add(new ColumnPanel.EntryItem(
                                        packName, 0xFFEAEAEA, rightText, rightColor,
                                        Files.exists(packPath) ? packPath : null, 0xFF3CB371, directTip,
                                        false, null, true, false, false
                                ));
                            }
                        } else {
                            int slash = rel.indexOf('/');
                            String topName = slash > 0 ? rel.substring(0, slash) : rel;
                            if (seenCfg.add(topName)) {
                                String label = slash > 0 ? topName + "/" : topName;
                                String tip = FileScanner.CONFIG_DESCRIPTIONS.getOrDefault(topName, "模组或系统配置文件");
                                cfgBox.items.add(new ColumnPanel.EntryItem(
                                        label, 0xFFEAEAEA, prefix, sameHash ? 0xFF88AAFF : (exists ? 0xFFFFCC44 : DIRECT_GREEN),
                                        null, 0xFFD8DEE9, tip,
                                        false, null, true, false, false
                                ));
                            }
                        }
                    }

                    modsBox.title = "模组 (" + modsBox.items.size() + ")";
                    rpBox.title = "资源包 (" + rpBox.items.size() + ")";
                    spBox.title = "光影 (" + spBox.items.size() + ")";
                    cfgBox.title = "配置与附加目录 (" + cfgBox.items.size() + ")";
                }

                final int finalNew = newCount;
                final int finalOver = overwriteCount;
                final int finalSkip = skippedSameCount;
                final long finalRelay = relayConsumeBytes;
                if (this.client != null) {
                    this.client.execute(() -> {
                        this.pendingInfo = info;
                        this.statusMessage = Text.literal(
                                String.format("预览就绪：新增 %d、覆盖 %d、跳过 %d（预计消耗 %s 导入额度）点击【确认导入】开始",
                                        finalNew, finalOver, finalSkip, formatSize(finalRelay))
                        ).formatted(Formatting.GREEN);
                        this.busy = false;
                        this.lookupBtn.active = true;
                        this.confirmBtn.active = true;
                        this.restoreBtn.active = true;
                    });
                }
            } catch (Exception e) {
                if (this.client != null) {
                    this.client.execute(() -> {
                        synchronized (columnPanel) {
                            columnPanel.clearAll();
                        }
                        this.statusMessage = Text.literal(e.getMessage()).formatted(Formatting.RED);
                        this.busy = false;
                        this.lookupBtn.active = true;
                        this.restoreBtn.active = true;
                    });
                }
            }
        });
    }

    private void executeConfirmedImport() {
        if (busy || pendingInfo == null) return;
        ApiClient.TransferInfo info = pendingInfo;
        busy = true;
        lookupBtn.active = false;
        confirmBtn.active = false;
        restoreBtn.active = false;
        showProgress = true;
        progress = 0.05f;
        statusMessage = Text.literal("正在准备增量下载...").formatted(Formatting.YELLOW);

        CompletableFuture.runAsync(() -> {
            try {
                String serverUrl = ModConfig.getServerUrl();
                InstanceScanner.InstanceInfo current = InstanceScanner.scanCurrentInstance();

                EnvironmentImporter.ImportResult res = EnvironmentImporter.importIncremental(serverUrl, info, (p, msg) -> {
                    if (this.client != null) {
                        this.client.execute(() -> {
                            this.progress = p;
                            this.statusMessage = Text.literal(msg).formatted(Formatting.YELLOW);
                        });
                    }
                });

                YcStorage.appendHistory(current.gameDir(), "导入", info.code(),
                        "MC " + info.mcVersion() + " | 新增 " + res.addedCount() + "、覆盖 " + res.overwrittenCount() + "、失败 " + res.failedCount());

                if (this.client != null) {
                    this.client.execute(() -> {
                        this.progress = 1.0f;
                        if (res.success()) {
                            MutableText msg = Text.literal("导入完成 ").formatted(Formatting.GREEN)
                                    .append(Text.literal("请重启游戏！").formatted(Formatting.RED, Formatting.BOLD))
                                    .append(Text.literal(String.format("（新增%d个、失败%d个、覆盖%d个）",
                                            res.addedCount(), res.failedCount(), res.overwrittenCount())).formatted(Formatting.WHITE));
                            this.statusMessage = msg;
                        } else {
                            this.statusMessage = Text.literal(res.errorMessage()).formatted(Formatting.RED);
                        }
                        this.busy = false;
                        this.lookupBtn.active = true;
                        this.confirmBtn.active = false;
                        this.restoreBtn.active = true;
                        this.pendingInfo = null;
                    });
                }
            } catch (Exception e) {
                if (this.client != null) {
                    this.client.execute(() -> {
                        this.showProgress = false;
                        this.statusMessage = Text.literal("导入失败: " + e.getMessage()).formatted(Formatting.RED);
                        this.busy = false;
                        this.lookupBtn.active = true;
                        this.confirmBtn.active = true;
                        this.restoreBtn.active = true;
                    });
                }
            }
        });
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int centerX = this.width / 2;
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, centerX, 10, 0xFFFFFFFF);

        int marginX = 16;
        int listY = 54;
        int listW = this.width - marginX * 2;
        int listH = this.height - 120;
        synchronized (columnPanel) {
            columnPanel.render(context, this.textRenderer, marginX, listY, listW, listH, mouseX, mouseY);
        }

        int barY = this.height - 58;
        if (showProgress) {
            int barX = marginX;
            int barW = listW;
            int barH = 8;
            context.fill(barX, barY, barX + barW, barY + barH, 0xAA222222);
            int fillW = Math.round(barW * Math.max(0f, Math.min(1f, progress)));
            int barColor = progress >= 1f ? DIRECT_GREEN : 0xFF44AAFF;
            context.fill(barX, barY, barX + fillW, barY + barH, barColor);
        }

        context.drawCenteredTextWithShadow(this.textRenderer, statusMessage, centerX, this.height - 46, 0xFFFFFFFF);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int marginX = 16;
        int listY = 54;
        int listW = this.width - marginX * 2;
        int listH = this.height - 120;
        synchronized (columnPanel) {
            if (columnPanel.mouseScrolled(mouseX, mouseY, verticalAmount, marginX, listY, listW, listH)) {
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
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
