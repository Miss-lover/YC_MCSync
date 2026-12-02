package com.mcsync.ui;

import com.mcsync.config.ExportRecordStore;
import com.mcsync.config.ModConfig;
import com.mcsync.config.YcStorage;
import com.mcsync.exporter.EnvironmentExporter;
import com.mcsync.network.ApiClient;
import com.mcsync.network.ModrinthClient;
import com.mcsync.scanner.FileScanner;
import com.mcsync.scanner.InstanceScanner;
import com.mcsync.validator.HashValidator;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

public class ExportScreen extends Screen {
    private static final int DIRECT_GREEN = 0xFF55FF55;

    private final Screen parent;
    private final ColumnPanel columnPanel = new ColumnPanel();

    private final Set<String> uncheckedRpKeys = new LinkedHashSet<>();
    private final Set<String> uncheckedSpKeys = new LinkedHashSet<>();
    private final Set<String> checkedExtraConfigKeys = new LinkedHashSet<>();

    private final Map<String, String> modrinthUrlsBySha1 = new ConcurrentHashMap<>();
    private final Map<Path, Boolean> fileDirectCache = new ConcurrentHashMap<>();

    private FileScanner.ScanResult lastScan;
    private String statusText = "正在扫描并校验当前环境...";
    private int statusColor = 0xFFCCCCCC;
    private String transferCode = "";
    private float progress = 0f;
    private boolean showProgress = false;
    private boolean busy = false;
    private boolean canExport = false;
    private boolean modrinthResolved = false;

    private AtomicBoolean cancelledFlag = new AtomicBoolean(false);
    private CompletableFuture<?> activeTask;

    private ButtonWidget exportBtn;
    private ButtonWidget recordsBtn;
    private ButtonWidget copyBtn;

    public ExportScreen(Screen parent) {
        super(Text.literal("YC_MCSync - 将当前配置导出"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;

        this.exportBtn = this.addDrawableChild(ButtonWidget.builder(
                Text.literal("导出并生成迁移码"),
                btn -> startCloudExport()
        ).position(centerX - 205, this.height - 32).size(135, 20).build());
        this.exportBtn.active = canExport && !busy;

        this.recordsBtn = this.addDrawableChild(ButtonWidget.builder(
                Text.literal("导出记录"),
                btn -> this.client.setScreen(new ExportRecordsScreen(this))
        ).position(centerX - 64, this.height - 32).size(72, 20).build());

        this.copyBtn = this.addDrawableChild(ButtonWidget.builder(
                Text.literal("复制迁移码"),
                btn -> {
                    if (this.client != null && !transferCode.isEmpty()) {
                        this.client.keyboard.setClipboard(transferCode);
                        this.statusText = "已复制迁移码到剪贴板: " + transferCode;
                        this.statusColor = DIRECT_GREEN;
                    }
                }
        ).position(centerX + 14, this.height - 32).size(86, 20).build());
        this.copyBtn.visible = !transferCode.isEmpty();

        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("返回"),
                btn -> this.close()
        ).position(centerX + 106, this.height - 32).size(98, 20).build());

        scanAndPopulate();
    }

    private void scanAndPopulate() {
        this.canExport = false;
        this.modrinthResolved = false;
        if (this.exportBtn != null) {
            this.exportBtn.active = false;
        }
        CompletableFuture.runAsync(() -> {
            try {
                InstanceScanner.InstanceInfo info = InstanceScanner.scanCurrentInstance();
                FileScanner.ScanResult scan = FileScanner.scanEnvironment(info.gameDir());
                this.lastScan = scan;
                this.modrinthResolved = false;

                populateColumns(scan);
                if (this.client != null) {
                    this.client.execute(() -> {
                        this.statusText = "正在匹配 Modrinth 直链以计算预计消耗额度...";
                        this.statusColor = 0xFFCCCCCC;
                    });
                }

                // Compute SHA-1 and query Modrinth for all valid mods, resourcepacks, shaderpacks
                Map<Path, String> sha1ByPath = new LinkedHashMap<>();
                for (FileScanner.ModItem m : scan.mods()) {
                    if (m.valid() && m.size() >= 4096) {
                        sha1ByPath.put(m.file(), HashValidator.sha1AndSha256(m.file()).sha1());
                    }
                }
                for (FileScanner.PackItem rp : scan.resourcePacks()) {
                    if (rp.valid()) {
                        for (Path f : rp.files()) {
                            if (Files.isRegularFile(f) && Files.size(f) >= 4096) {
                                sha1ByPath.put(f, HashValidator.sha1AndSha256(f).sha1());
                            }
                        }
                    }
                }
                for (FileScanner.PackItem sp : scan.shaderPacks()) {
                    if (sp.valid()) {
                        for (Path f : sp.files()) {
                            if (Files.isRegularFile(f) && Files.size(f) >= 4096) {
                                sha1ByPath.put(f, HashValidator.sha1AndSha256(f).sha1());
                            }
                        }
                    }
                }

                if (!sha1ByPath.isEmpty()) {
                    Map<String, String> found = ModrinthClient.lookupBySha1(sha1ByPath.values().stream().distinct().toList());
                    modrinthUrlsBySha1.putAll(found);
                    for (Map.Entry<Path, String> e : sha1ByPath.entrySet()) {
                        fileDirectCache.put(e.getKey(), modrinthUrlsBySha1.containsKey(e.getValue()));
                    }
                }

                this.modrinthResolved = true;
                populateColumns(scan);

                if (this.client != null) {
                    this.client.execute(this::refreshSummaryAndTitles);
                }
            } catch (Exception e) {
                if (this.client != null) {
                    this.client.execute(() -> {
                        this.statusText = "扫描失败: " + e.getMessage();
                        this.statusColor = 0xFFFF5555;
                    });
                }
            }
        });
    }

    private void populateColumns(FileScanner.ScanResult scan) {
        synchronized (columnPanel) {
            columnPanel.clearAll();

            // Box 0: Mods
            ColumnPanel.Box modsBox = columnPanel.getBox(0);
            for (FileScanner.ModItem m : scan.mods()) {
                if (!m.valid()) {
                    modsBox.items.add(new ColumnPanel.EntryItem(
                            m.displayName(), 0xFF999999, "无效", 0xFF777777,
                            null, 0xFF444444, "无效文件 不支持导出",
                            false, null, false, true, false
                    ));
                } else {
                    boolean isDirect = Boolean.TRUE.equals(fileDirectCache.get(m.file()));
                    int sizeColor = isDirect ? DIRECT_GREEN : (m.oversized() ? 0xFFFFCC44 : 0xFF9AA4B2);
                    String tip = isDirect
                            ? "Modrinth 公开直链（不消耗导出额度）"
                            : (m.oversized() ? "超过200MB且未在 Modrinth 收录，无法中转" : null);
                    modsBox.items.add(new ColumnPanel.EntryItem(
                            m.displayName(), 0xFFEAEAEA, formatSize(m.size()), sizeColor,
                            m.file(), 0xFFD4A024, tip,
                            false, null, true, false, false
                    ));
                }
            }

            // Box 1: ResourcePacks
            ColumnPanel.Box rpBox = columnPanel.getBox(1);
            long rpAllValid = scan.resourcePacks().stream()
                    .filter(FileScanner.PackItem::valid).mapToLong(FileScanner.PackItem::totalBytes).sum();
            rpBox.showCheckboxes = rpAllValid > FileScanner.MAX_CATEGORY_BYTES;
            for (FileScanner.PackItem rp : scan.resourcePacks()) {
                if (!rp.valid()) {
                    rpBox.items.add(new ColumnPanel.EntryItem(
                            rp.displayName(), 0xFF999999, "无效", 0xFF777777,
                            null, 0xFF444444, "无效文件 不支持导出",
                            false, null, false, true, false
                    ));
                } else {
                    boolean checked = !uncheckedRpKeys.contains(rp.key());
                    boolean isDirect = isPackAllDirect(rp);
                    int sizeColor = isDirect ? DIRECT_GREEN : (rp.oversized() ? 0xFFFFCC44 : 0xFF9AA4B2);
                    String tip = isDirect
                            ? "Modrinth 公开直链（不消耗导出额度）"
                            : (rp.oversized() ? "超过200MB且未在 Modrinth 收录，需取消勾选" : null);
                    rpBox.items.add(new ColumnPanel.EntryItem(
                            rp.displayName(), 0xFFEAEAEA, formatSize(rp.totalBytes()), sizeColor,
                            rp.rootPath(), 0xFF3A7BD5, tip,
                            true, rp.key(), checked, false, false
                    ));
                }
            }

            // Box 2: ShaderPacks
            ColumnPanel.Box spBox = columnPanel.getBox(2);
            long spAllValid = scan.shaderPacks().stream()
                    .filter(FileScanner.PackItem::valid).mapToLong(FileScanner.PackItem::totalBytes).sum();
            spBox.showCheckboxes = spAllValid > FileScanner.MAX_CATEGORY_BYTES;
            for (FileScanner.PackItem sp : scan.shaderPacks()) {
                if (!sp.valid()) {
                    spBox.items.add(new ColumnPanel.EntryItem(
                            sp.displayName(), 0xFF999999, "无效", 0xFF777777,
                            null, 0xFF444444, "无效文件 不支持导出",
                            false, null, false, true, false
                    ));
                } else {
                    boolean checked = !uncheckedSpKeys.contains(sp.key());
                    boolean isDirect = isPackAllDirect(sp);
                    int sizeColor = isDirect ? DIRECT_GREEN : (sp.oversized() ? 0xFFFFCC44 : 0xFF9AA4B2);
                    String tip = isDirect
                            ? "Modrinth 公开直链（不消耗导出额度）"
                            : (sp.oversized() ? "超过200MB且未在 Modrinth 收录，需取消勾选" : null);
                    spBox.items.add(new ColumnPanel.EntryItem(
                            sp.displayName(), 0xFFEAEAEA, formatSize(sp.totalBytes()), sizeColor,
                            sp.rootPath(), 0xFF3CB371, tip,
                            true, sp.key(), checked, false, false
                    ));
                }
            }

            // Box 3: Configs & Whitelisted Mod Dirs
            ColumnPanel.Box cfgBox = columnPanel.getBox(3);
            for (FileScanner.ConfigEntry cfg : scan.configs()) {
                if (cfg.oversized()) {
                    cfgBox.items.add(new ColumnPanel.EntryItem(
                            cfg.displayName(), 0xFFFF5555, "文件过大", 0xFFFF5555,
                            null, 0xFF883333, cfg.tooltip() + "（超过200MB，不支持中转导出）",
                            false, null, false, false, true
                    ));
                } else if (cfg.optional()) {
                    boolean checked = checkedExtraConfigKeys.contains(cfg.key());
                    cfgBox.items.add(new ColumnPanel.EntryItem(
                            cfg.displayName(), 0xFFEAEAEA, formatSize(cfg.totalBytes()), 0xFF9AA4B2,
                            null, 0xFF9AA4B2, cfg.tooltip(),
                            true, "cfg:" + cfg.key(), checked, false, false
                    ));
                } else {
                    cfgBox.items.add(new ColumnPanel.EntryItem(
                            cfg.displayName(), 0xFFEAEAEA, formatSize(cfg.totalBytes()), 0xFF9AA4B2,
                            null, 0xFFD8DEE9, cfg.tooltip(),
                            false, null, true, false, false
                    ));
                }
            }
        }
    }

    private boolean isPackAllDirect(FileScanner.PackItem pack) {
        if (pack.files().isEmpty()) return false;
        boolean hasFile = false;
        for (Path f : pack.files()) {
            try {
                if (Files.isRegularFile(f) && Files.size(f) >= 4096) {
                    hasFile = true;
                    if (!Boolean.TRUE.equals(fileDirectCache.get(f))) {
                        return false;
                    }
                }
            } catch (Exception ignored) {
                return false;
            }
        }
        return hasFile;
    }

    private void refreshSummaryAndTitles() {
        if (lastScan == null) return;

        long modsBytes = 0L;
        long relayModsBytes = 0L;
        for (FileScanner.ModItem m : lastScan.mods()) {
            if (m.valid()) {
                modsBytes += m.size();
                if (!Boolean.TRUE.equals(fileDirectCache.get(m.file()))) {
                    relayModsBytes += m.size();
                }
            }
        }

        long rpSelectedBytes = 0L;
        long relayRpBytes = 0L;
        for (FileScanner.PackItem rp : lastScan.resourcePacks()) {
            if (rp.valid() && !uncheckedRpKeys.contains(rp.key())) {
                rpSelectedBytes += rp.totalBytes();
                for (Path f : rp.files()) {
                    try {
                        if (Files.isRegularFile(f) && !Boolean.TRUE.equals(fileDirectCache.get(f))) {
                            relayRpBytes += Files.size(f);
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        long spSelectedBytes = 0L;
        long relaySpBytes = 0L;
        for (FileScanner.PackItem sp : lastScan.shaderPacks()) {
            if (sp.valid() && !uncheckedSpKeys.contains(sp.key())) {
                spSelectedBytes += sp.totalBytes();
                for (Path f : sp.files()) {
                    try {
                        if (Files.isRegularFile(f) && !Boolean.TRUE.equals(fileDirectCache.get(f))) {
                            relaySpBytes += Files.size(f);
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        long cfgBytes = 0L;
        for (FileScanner.ConfigEntry cfg : lastScan.configs()) {
            if (!cfg.oversized() && (!cfg.optional() || checkedExtraConfigKeys.contains(cfg.key()))) {
                cfgBytes += cfg.totalBytes();
            }
        }

        boolean rpOver = relayRpBytes > FileScanner.MAX_CATEGORY_BYTES;
        boolean spOver = relaySpBytes > FileScanner.MAX_CATEGORY_BYTES;

        ColumnPanel.Box modsBox = columnPanel.getBox(0);
        modsBox.title = "模组 (" + formatSize(modsBytes) + ")";
        modsBox.titleColor = 0xFFFFFFFF;

        ColumnPanel.Box rpBox = columnPanel.getBox(1);
        rpBox.title = "资源包 (" + formatSize(rpSelectedBytes) + ")";
        rpBox.titleColor = rpOver ? 0xFFFFCC44 : 0xFFFFFFFF;

        ColumnPanel.Box spBox = columnPanel.getBox(2);
        spBox.title = "光影 (" + formatSize(spSelectedBytes) + ")";
        spBox.titleColor = spOver ? 0xFFFFCC44 : 0xFFFFFFFF;

        ColumnPanel.Box cfgBox = columnPanel.getBox(3);
        cfgBox.title = "配置与附加目录 (" + formatSize(cfgBytes) + ")";
        cfgBox.titleColor = 0xFFFFFFFF;

        this.canExport = modrinthResolved;
        if (this.exportBtn != null) {
            this.exportBtn.active = this.canExport && !busy;
        }

        if (!busy && modrinthResolved) {
            long total = modsBytes + rpSelectedBytes + spSelectedBytes + cfgBytes;
            long relayTotal = relayModsBytes + relayRpBytes + relaySpBytes + cfgBytes;
            this.statusText = String.format(
                    "扫描完成（合计 %s · 预计消耗 %s 导出额度）点击下方按钮导出",
                    formatSize(total), formatSize(relayTotal)
            );
            this.statusColor = (rpOver || spOver) ? 0xFFFFCC44 : 0xFFCCCCCC;
        }
    }

    private List<Path> collectSelectedFiles() {
        List<Path> list = new ArrayList<>();
        if (lastScan == null) return list;

        for (FileScanner.ModItem m : lastScan.mods()) {
            if (m.valid()) list.add(m.file());
        }
        for (FileScanner.PackItem rp : lastScan.resourcePacks()) {
            if (rp.valid() && !uncheckedRpKeys.contains(rp.key())) {
                list.addAll(rp.files());
            }
        }
        for (FileScanner.PackItem sp : lastScan.shaderPacks()) {
            if (sp.valid() && !uncheckedSpKeys.contains(sp.key())) {
                list.addAll(sp.files());
            }
        }
        for (FileScanner.ConfigEntry cfg : lastScan.configs()) {
            if (!cfg.oversized() && (!cfg.optional() || checkedExtraConfigKeys.contains(cfg.key()))) {
                list.addAll(cfg.files());
            }
        }
        return list;
    }

    private void startCloudExport() {
        if (busy || !canExport || !modrinthResolved || lastScan == null) return;
        busy = true;
        exportBtn.active = false;
        copyBtn.visible = false;
        transferCode = "";
        showProgress = true;
        progress = 0.05f;
        statusText = "正在校验中转额度并整理文件...";
        statusColor = 0xFFFFFF55;

        cancelledFlag = new AtomicBoolean(false);
        final AtomicBoolean currentCancel = cancelledFlag;
        final List<Path> selectedFiles = collectSelectedFiles();

        activeTask = CompletableFuture.runAsync(() -> {
            Path bundleZip = null;
            try {
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc != null && mc.options != null) {
                    CompletableFuture<Void> flush = new CompletableFuture<>();
                    mc.execute(() -> {
                        try {
                            mc.options.write();
                        } finally {
                            flush.complete(null);
                        }
                    });
                    flush.get();
                }

                if (currentCancel.get()) throw new CancellationException();

                EnvironmentExporter.PreparedUpload prep = EnvironmentExporter.prepareIncrementalUpload(
                        selectedFiles, modrinthUrlsBySha1, currentCancel
                );
                if (currentCancel.get()) throw new CancellationException();

                InstanceScanner.InstanceInfo info = InstanceScanner.scanCurrentInstance();
                String serverUrl = ModConfig.getServerUrl();

                if (this.client != null) {
                    this.client.execute(() -> {
                        if (!currentCancel.get()) {
                            this.progress = 0.20f;
                            this.statusText = "正在校验中转额度并向服务器查重...";
                        }
                    });
                }

                ApiClient.InitV2Response init = ApiClient.initUploadV2(
                        serverUrl,
                        info.mcVersion(),
                        info.loaderType(),
                        info.loaderVersion(),
                        prep.entries().size(),
                        prep.totalBytes(),
                        prep.entries()
                );

                if (currentCancel.get()) throw new CancellationException();

                List<String> missingHashes = init.missingBlobHashes() != null ? init.missingBlobHashes() : List.of();

                Map<String, Path> missingFiles = new LinkedHashMap<>();
                long totalUploadBytes = 0L;
                for (String h : missingHashes) {
                    Path p = prep.blobFilesByHash().get(h);
                    if (p != null) {
                        missingFiles.put(h, p);
                        totalUploadBytes += Files.size(p);
                    }
                }

                if (init.needConfigBundle()) {
                    bundleZip = EnvironmentExporter.buildConfigBundle(prep);
                    totalUploadBytes += Files.size(bundleZip);
                }

                final long finalTotalUpload = totalUploadBytes;
                long uploadedAcc = 0L;
                int blobIdx = 0;

                for (Map.Entry<String, Path> entry : missingFiles.entrySet()) {
                    if (currentCancel.get()) throw new CancellationException();
                    blobIdx++;
                    final int curIdx = blobIdx;
                    final long baseAcc = uploadedAcc;
                    long fileSz = Files.size(entry.getValue());

                    ApiClient.uploadBlob(serverUrl, init, entry.getKey(), entry.getValue(), currentCancel, (sent, sz) -> {
                        if (this.client != null && !currentCancel.get()) {
                            float ratio = finalTotalUpload > 0 ? (float) (baseAcc + sent) / (float) finalTotalUpload : 0.5f;
                            int pct = Math.min(100, Math.round(ratio * 100));
                            this.client.execute(() -> {
                                this.progress = 0.20f + ratio * 0.72f;
                                this.statusText = String.format("正在上传差异文件 (%d/%d) %d%%",
                                        curIdx, missingFiles.size(), pct);
                            });
                        }
                    });
                    uploadedAcc += fileSz;
                }

                if (init.needConfigBundle() && bundleZip != null) {
                    if (currentCancel.get()) throw new CancellationException();
                    if (this.client != null) {
                        this.client.execute(() -> {
                            if (!currentCancel.get()) {
                                this.progress = 0.90f;
                                this.statusText = "正在上传配置包...";
                            }
                        });
                    }
                    ApiClient.uploadBundle(serverUrl, init, bundleZip, currentCancel, null);
                }

                if (currentCancel.get()) throw new CancellationException();

                if (this.client != null) {
                    this.client.execute(() -> {
                        this.progress = 0.96f;
                        this.statusText = "正在生成迁移码...";
                    });
                }

                ApiClient.CompleteResponse done = ApiClient.completeUpload(serverUrl, init.taskId(), init.uploadToken());

                ExportRecordStore.ExportRecord rec = new ExportRecordStore.ExportRecord();
                rec.code = done.code();
                rec.mcVersion = info.mcVersion();
                rec.createdAt = Instant.now().toString();
                rec.expiresAt = done.expiresAt();
                rec.totalBytes = prep.totalBytes();
                rec.files = prep.relativePaths();
                ExportRecordStore.addRecord(info.gameDir(), rec);

                YcStorage.appendHistory(info.gameDir(), "导出", done.code(),
                        "MC " + info.mcVersion() + " | " + prep.entries().size() + " 个文件");

                if (this.client != null) {
                    this.client.execute(() -> {
                        this.progress = 1.0f;
                        this.transferCode = done.code();
                        this.statusText = "导出成功！迁移码（24小时有效）: " + done.code();
                        this.statusColor = 0xFFFFDD44;
                        this.copyBtn.visible = true;
                        this.busy = false;
                        this.exportBtn.active = this.canExport;
                    });
                }
            } catch (CancellationException ignored) {
            } catch (Exception e) {
                if (!currentCancel.get() && this.client != null) {
                    this.client.execute(() -> {
                        this.showProgress = false;
                        this.statusText = "导出失败: " + e.getMessage();
                        this.statusColor = 0xFFFF5555;
                        this.busy = false;
                        this.exportBtn.active = this.canExport;
                    });
                }
            } finally {
                if (bundleZip != null) {
                    try {
                        Files.deleteIfExists(bundleZip);
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int centerX = this.width / 2;
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, centerX, 12, 0xFFFFFFFF);

        int marginX = 16;
        int listY = 30;
        int listW = this.width - marginX * 2;
        int listH = this.height - 96;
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

        context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(statusText), centerX, this.height - 46, statusColor);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (!busy) {
            int marginX = 16;
            int listY = 30;
            int listW = this.width - marginX * 2;
            int listH = this.height - 96;
            synchronized (columnPanel) {
                boolean handled = columnPanel.mouseClicked(click.x(), click.y(), click.button(), marginX, listY, listW, listH, item -> {
                    if (item.toggleKey != null) {
                        if (item.toggleKey.startsWith("resourcepacks/")) {
                            if (item.checked) uncheckedRpKeys.remove(item.toggleKey);
                            else uncheckedRpKeys.add(item.toggleKey);
                        } else if (item.toggleKey.startsWith("shaderpacks/")) {
                            if (item.checked) uncheckedSpKeys.remove(item.toggleKey);
                            else uncheckedSpKeys.add(item.toggleKey);
                        } else if (item.toggleKey.startsWith("cfg:")) {
                            String k = item.toggleKey.substring(4);
                            if (item.checked) checkedExtraConfigKeys.add(k);
                            else checkedExtraConfigKeys.remove(k);
                        }
                        refreshSummaryAndTitles();
                    }
                });
                if (handled) return true;
            }
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int marginX = 16;
        int listY = 30;
        int listW = this.width - marginX * 2;
        int listH = this.height - 96;
        synchronized (columnPanel) {
            if (columnPanel.mouseScrolled(mouseX, mouseY, verticalAmount, marginX, listY, listW, listH)) {
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void close() {
        cancelledFlag.set(true);
        if (activeTask != null) activeTask.cancel(true);
        busy = false;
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
