package com.mcsync.ui;

import com.mcsync.config.ExportRecordStore;
import com.mcsync.scanner.FileScanner;
import com.mcsync.scanner.InstanceScanner;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

public class ManifestPreviewScreen extends Screen {
    private final Screen parent;
    private final ExportRecordStore.ExportRecord record;
    private final ColumnPanel columnPanel = new ColumnPanel();

    public ManifestPreviewScreen(Screen parent, ExportRecordStore.ExportRecord record) {
        super(Text.literal("YC_MCSync - 配置清单 (" + record.code + ")"));
        this.parent = parent;
        this.record = record;
    }

    @Override
    protected void init() {
        int centerX = this.width / 2;
        this.addDrawableChild(ButtonWidget.builder(
                Text.literal("返回"),
                btn -> this.close()
        ).position(centerX - 80, this.height - 32).size(160, 20).build());

        Path gameDir = InstanceScanner.scanCurrentInstance().gameDir();
        ColumnPanel.Box modsBox = columnPanel.getBox(0);
        ColumnPanel.Box rpBox = columnPanel.getBox(1);
        ColumnPanel.Box spBox = columnPanel.getBox(2);
        ColumnPanel.Box cfgBox = columnPanel.getBox(3);

        columnPanel.clearAll();
        Set<String> seenRp = new LinkedHashSet<>();
        Set<String> seenSp = new LinkedHashSet<>();
        Set<String> seenCfg = new LinkedHashSet<>();

        if (record.files != null) {
            for (String rel : record.files) {
                if (rel.startsWith("mods/")) {
                    Path local = gameDir.resolve(rel);
                    modsBox.items.add(new ColumnPanel.EntryItem(
                            rel.substring("mods/".length()), 0xFFEAEAEA, "", 0xFF88CCFF,
                            Files.exists(local) ? local : null, 0xFFD4A024, null,
                            false, null, true, false, false
                    ));
                } else if (rel.startsWith("resourcepacks/")) {
                    String sub = rel.substring("resourcepacks/".length());
                    int slash = sub.indexOf('/');
                    String packName = slash > 0 ? sub.substring(0, slash) : sub;
                    if (seenRp.add(packName)) {
                        Path local = gameDir.resolve("resourcepacks").resolve(packName);
                        rpBox.items.add(new ColumnPanel.EntryItem(
                                packName, 0xFFEAEAEA, "", 0xFF88FFAA,
                                Files.exists(local) ? local : null, 0xFF3A7BD5, null,
                                false, null, true, false, false
                        ));
                    }
                } else if (rel.startsWith("shaderpacks/")) {
                    String sub = rel.substring("shaderpacks/".length());
                    int slash = sub.indexOf('/');
                    String packName = slash > 0 ? sub.substring(0, slash) : sub;
                    if (seenSp.add(packName)) {
                        Path local = gameDir.resolve("shaderpacks").resolve(packName);
                        spBox.items.add(new ColumnPanel.EntryItem(
                                packName, 0xFFEAEAEA, "", 0xFFCC99FF,
                                Files.exists(local) ? local : null, 0xFF3CB371, null,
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
                                label, 0xFFEAEAEA, "", 0xFFFFCC77,
                                null, 0xFFD8DEE9, tip,
                                false, null, true, false, false
                        ));
                    }
                }
            }
        }

        modsBox.title = "模组 (" + modsBox.items.size() + ")";
        rpBox.title = "资源包 (" + rpBox.items.size() + ")";
        spBox.title = "光影 (" + spBox.items.size() + ")";
        cfgBox.title = "配置与附加目录 (" + cfgBox.items.size() + ")";
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int centerX = this.width / 2;
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, centerX, 12, 0xFFFFFFFF);
        columnPanel.render(context, this.textRenderer, 16, 30, this.width - 32, this.height - 72, mouseX, mouseY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (columnPanel.mouseScrolled(mouseX, mouseY, verticalAmount, 16, 30, this.width - 32, this.height - 72)) {
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public void close() {
        if (this.client != null) {
            this.client.setScreen(this.parent);
        }
    }
}
