package com.mcsync.ui;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class ColumnPanel {

    public static final int COLOR_MODS = 0xFFFFCC44;       // Gold
    public static final int COLOR_RP = 0xFF55AAFF;         // Blue
    public static final int COLOR_SP = 0xFF55FF88;         // Green
    public static final int COLOR_CFG = 0xFFFFFFFF;        // White

    public static class EntryItem {
        public final String displayName;
        public final int nameColor;
        public final String badge;
        public final int badgeColor;
        public final Path localFileForIcon;
        public final int fallbackColor;
        public final String tooltip;
        public final boolean toggleable;
        public final String toggleKey;
        public boolean checked;
        public final boolean invalid;
        public final boolean oversized;

        public EntryItem(
                String displayName,
                int nameColor,
                String badge,
                int badgeColor,
                Path localFileForIcon,
                int fallbackColor,
                String tooltip,
                boolean toggleable,
                String toggleKey,
                boolean checked,
                boolean invalid,
                boolean oversized
        ) {
            this.displayName = displayName;
            this.nameColor = nameColor;
            this.badge = badge;
            this.badgeColor = badgeColor;
            this.localFileForIcon = localFileForIcon;
            this.fallbackColor = fallbackColor;
            this.tooltip = tooltip;
            this.toggleable = toggleable;
            this.toggleKey = toggleKey;
            this.checked = checked;
            this.invalid = invalid;
            this.oversized = oversized;
        }
    }

    public static class Box {
        public String title;
        public int titleColor = 0xFFFFFFFF;
        public final int accentColor;
        public boolean showCheckboxes = false;
        public final List<EntryItem> items = new ArrayList<>();
        public double scrollOffset = 0;

        public Box(String title, int accentColor) {
            this.title = title;
            this.accentColor = accentColor;
        }
    }

    private static final int ROW_HEIGHT = 18;
    private static final int HEADER_HEIGHT = 18;
    private static final int COL_GAP = 6;
    private static final int BOX_GAP = 6;

    // 0 = Mods (Gold), 1 = ResourcePacks (Blue), 2 = ShaderPacks (Green), 3 = Configs (White)
    private final List<Box> boxes = List.of(
            new Box("模组", COLOR_MODS),
            new Box("资源包", COLOR_RP),
            new Box("光影", COLOR_SP),
            new Box("配置与附加目录", COLOR_CFG)
    );

    public Box getBox(int idx) {
        return boxes.get(idx);
    }

    public void clearAll() {
        for (Box b : boxes) {
            b.items.clear();
            b.scrollOffset = 0;
            b.showCheckboxes = false;
            b.titleColor = 0xFFFFFFFF;
        }
    }

    private int[][] computeBoxBounds(int x, int y, int width, int height) {
        int colW = (width - COL_GAP * 2) / 3;
        int c1x = x;
        int c2x = x + colW + COL_GAP;
        int c3x = x + (colW + COL_GAP) * 2;
        int halfH = (height - BOX_GAP) / 2;

        return new int[][]{
                {c1x, y, colW, height},
                {c2x, y, colW, halfH},
                {c2x, y + halfH + BOX_GAP, colW, height - halfH - BOX_GAP},
                {c3x, y, colW, height}
        };
    }

    public void render(DrawContext context, TextRenderer textRenderer, int x, int y, int width, int height, int mouseX, int mouseY) {
        int[][] bounds = computeBoxBounds(x, y, width, height);
        String hoveredTooltip = null;

        for (int i = 0; i < boxes.size(); i++) {
            Box box = boxes.get(i);
            int bx = bounds[i][0];
            int by = bounds[i][1];
            int bw = bounds[i][2];
            int bh = bounds[i][3];

            context.fill(bx, by, bx + bw, by + bh, 0x8810141C);
            context.fill(bx, by, bx + bw, by + HEADER_HEIGHT, 0xCC1E2636);
            // 3px category accent bar on header left
            context.fill(bx, by, bx + 3, by + HEADER_HEIGHT, box.accentColor);

            String header = trimToWidth(textRenderer, box.title, bw - 12);
            context.drawTextWithShadow(textRenderer, header, bx + 7, by + 5, box.titleColor);

            int listTop = by + HEADER_HEIGHT + 2;
            int listHeight = Math.max(1, bh - HEADER_HEIGHT - 4);
            int maxScroll = Math.max(0, box.items.size() * ROW_HEIGHT - listHeight);
            if (box.scrollOffset > maxScroll) box.scrollOffset = maxScroll;
            if (box.scrollOffset < 0) box.scrollOffset = 0;

            context.enableScissor(bx + 1, listTop, bx + bw - 1, by + bh - 2);
            for (int r = 0; r < box.items.size(); r++) {
                int ry = listTop + r * ROW_HEIGHT - (int) box.scrollOffset;
                if (ry + ROW_HEIGHT < listTop || ry > by + bh) continue;

                EntryItem item = box.items.get(r);
                if (r % 2 == 1) {
                    context.fill(bx + 2, ry, bx + bw - 2, ry + ROW_HEIGHT, 0x22FFFFFF);
                }

                boolean canShowCheckbox = item.toggleable && !item.invalid && !item.oversized && (box.showCheckboxes || i == 3);
                int iconX = bx + 4;
                if (canShowCheckbox) {
                    int cbX = bx + 4;
                    int cbY = ry + 3;
                    context.fill(cbX, cbY, cbX + 12, cbY + 12, item.checked ? 0xFF2E8B57 : 0xFF333C4A);
                    if (item.checked) {
                        context.drawTextWithShadow(textRenderer, "✓", cbX + 2, cbY + 2, 0xFFFFFFFF);
                    }
                    iconX = bx + 19;
                }

                if (item.invalid) {
                    context.fill(iconX + 1, ry + 3, iconX + 13, ry + 15, 0xFF444444);
                } else {
                    Identifier iconId = IconCache.getIcon(item.localFileForIcon);
                    if (iconId != null) {
                        context.drawTexture(RenderPipelines.GUI_TEXTURED, iconId, iconX, ry + 2, 0, 0, 14, 14, 14, 14);
                    } else {
                        context.fill(iconX + 1, ry + 3, iconX + 13, ry + 15, item.fallbackColor);
                    }
                }

                int textX = iconX + 17;
                int badgeWidth = item.badge.isEmpty() ? 0 : textRenderer.getWidth(item.badge) + 6;
                int maxNameWidth = Math.max(20, bw - (textX - bx) - badgeWidth - 4);
                String name = trimToWidth(textRenderer, item.displayName, maxNameWidth);

                int drawNameColor = item.nameColor;
                if (canShowCheckbox && !item.checked) {
                    drawNameColor = 0xFF778090;
                }
                context.drawTextWithShadow(textRenderer, name, textX, ry + 5, drawNameColor);

                if (!item.badge.isEmpty()) {
                    int badgeX = bx + bw - textRenderer.getWidth(item.badge) - 4;
                    context.drawTextWithShadow(textRenderer, item.badge, badgeX, ry + 5, item.badgeColor);
                }

                if (item.tooltip != null && !item.tooltip.isEmpty()
                        && mouseX >= bx && mouseX <= bx + bw
                        && mouseY >= Math.max(listTop, ry) && mouseY <= Math.min(by + bh - 2, ry + ROW_HEIGHT)) {
                    hoveredTooltip = item.tooltip;
                }
            }
            context.disableScissor();
        }

        if (hoveredTooltip != null) {
            context.drawTooltip(textRenderer, Text.literal(hoveredTooltip), mouseX, mouseY);
        }
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button, int x, int y, int width, int height,
                                Consumer<EntryItem> onToggle) {
        if (button != 0) return false;
        int[][] bounds = computeBoxBounds(x, y, width, height);

        for (int i = 0; i < boxes.size(); i++) {
            int bx = bounds[i][0];
            int by = bounds[i][1];
            int bw = bounds[i][2];
            int bh = bounds[i][3];
            int listTop = by + HEADER_HEIGHT + 2;

            if (mouseX >= bx && mouseX <= bx + bw && mouseY >= listTop && mouseY <= by + bh - 2) {
                Box box = boxes.get(i);
                int relY = (int) (mouseY - listTop + box.scrollOffset);
                int idx = relY / ROW_HEIGHT;
                if (idx >= 0 && idx < box.items.size()) {
                    EntryItem item = box.items.get(idx);
                    boolean canToggle = item.toggleable && !item.invalid && !item.oversized && (box.showCheckboxes || i == 3);
                    if (canToggle) {
                        item.checked = !item.checked;
                        if (onToggle != null) onToggle.accept(item);
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double verticalAmount, int x, int y, int width, int height) {
        int[][] bounds = computeBoxBounds(x, y, width, height);
        for (int i = 0; i < boxes.size(); i++) {
            int bx = bounds[i][0];
            int by = bounds[i][1];
            int bw = bounds[i][2];
            int bh = bounds[i][3];
            if (mouseX >= bx && mouseX <= bx + bw && mouseY >= by && mouseY <= by + bh) {
                Box box = boxes.get(i);
                int listHeight = Math.max(1, bh - HEADER_HEIGHT - 4);
                int maxScroll = Math.max(0, box.items.size() * ROW_HEIGHT - listHeight);
                box.scrollOffset = Math.max(0, Math.min(maxScroll, box.scrollOffset - verticalAmount * ROW_HEIGHT * 1.5));
                return true;
            }
        }
        return false;
    }

    private static String trimToWidth(TextRenderer tr, String s, int maxWidth) {
        if (tr.getWidth(s) <= maxWidth) return s;
        String ellipsis = "..";
        int ellW = tr.getWidth(ellipsis);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (tr.getWidth(sb.toString() + c) + ellW > maxWidth) break;
            sb.append(c);
        }
        return sb + ellipsis;
    }
}
