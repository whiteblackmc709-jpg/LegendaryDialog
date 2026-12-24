package com.legendarydialog;

import com.legendarydialog.DialogConfig.*;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Forms for Java players without native dialogs (Paper 1.20.4 - 1.21.6, or older clients via ViaVersion).
 * Buttons are items, toggles flip, dropdowns cycle, sliders use clicks, text/money/player inputs are typed in chat
 * (30 s, "huy" cancels) and the GUI reopens. Size is automatic (27-54 slots) with a grey frame and pages.
 */
final class UniversalChestAdapter implements Listener, DialogAdapter {

    private static final int PER_ROW = 7, MAX_INNER_ROWS = 4;   // inner columns 1..7, a 6-row chest has 4 inner rows
    private static final long PROMPT_TICKS = 20L * 30;

    /** What the player has typed/selected so far; survives the chat prompt (the GUI is rebuilt from it). */
    private static final class State {
        final DialogConfig cfg;
        final Map<String, String> values;
        final Component error;

        State(DialogConfig cfg, Map<String, String> values, Component error) {
            this.cfg = cfg;
            this.values = values;
            this.error = error;
        }
    }

    /** One clickable slot: a Button, an Input, or a page arrow (nav -1 / +1). */
    private record Entry(Part part, boolean locked, int nav) { }

    private static final class Menu implements InventoryHolder {
        final State state;
        final Player player;   // whose language the static texts (hints, page info...) use
        final Map<Integer, Entry> slots = new HashMap<>();
        final Set<Integer> frame = new HashSet<>();   // grey glass: frame + divider row
        int info = -1, rows = 3, page, pages = 1;
        Inventory inventory;

        Menu(State state, Player player) { this.state = state; this.player = player; }
        @Override public @NotNull Inventory getInventory() { return inventory; }
    }

    private record Prompt(State state, Text input, int page) { }

    private final LegendaryDialogPlugin plugin;
    private final Map<UUID, Prompt> prompts = new ConcurrentHashMap<>();

    UniversalChestAdapter(LegendaryDialogPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void openDialog(Player p, DialogConfig cfg, Map<String, String> values, Component error) {
        ConfigManager.Settings s = plugin.config().settings();
        if (!s.legacy() || s.legacyMode().equals("NONE")) return;
        if (s.legacyMode().equals("NOTICE")) {
            if (error != null) p.sendMessage(error);
            plugin.config().send(p, "legacy-upgrade");
            return;
        }
        prompts.remove(p.getUniqueId());
        render(p, new State(cfg, new LinkedHashMap<>(values), error), 0);
    }

    @Override
    public void closeDialog(Player p) {
        prompts.remove(p.getUniqueId());
        p.closeInventory();
    }

    @Override
    public void cleanup(UUID id) { prompts.remove(id); }

    // ================================================================ layout

    private void render(Player p, State st, int page) {
        Menu m = new Menu(st, p);
        m.page = page;
        layout(p, m);
        m.inventory = Bukkit.createInventory(m, m.rows * 9, plugin.manager().comp(p, st.cfg.title(), st.values));
        fill(p, m);
        p.openInventory(m.inventory);
    }

    /**
     * Row 0 = frame + info book; inner rows = inputs, divider, buttons; last row = frame + Back/Exit (+ page arrows).
     * Content that does not fit in 4 inner rows is paginated. Buttons with an explicit slot: use a manual layout.
     */
    private void layout(Player p, Menu m) {
        DialogConfig cfg = m.state.cfg;
        m.slots.clear();
        m.frame.clear();
        List<Entry> inputs = new ArrayList<>(), buttons = new ArrayList<>();
        for (Input in : cfg.inputs()) inputs.add(new Entry(in, false, 0));
        for (Button b : cfg.buttons()) {
            boolean ok = plugin.manager().test(p, b.view(), m.state.values);
            if (ok || b.view().lock()) buttons.add(new Entry(b, !ok, 0));
        }
        Entry exit = cfg.exit() == null ? null : new Entry(cfg.exit(), false, 0);

        if (inputs.isEmpty() && buttons.stream().anyMatch(e -> ((Button) e.part()).slot() >= 0)) {
            manual(m, buttons, exit, cfg.rows());
            return;
        }
        int inRows = (int) Math.ceil(inputs.size() / (double) PER_ROW), btnRows = (int) Math.ceil(buttons.size() / (double) PER_ROW);
        boolean divider = !inputs.isEmpty() && !buttons.isEmpty();
        int inner = inRows + (divider ? 1 : 0) + btnRows;
        if (inner <= MAX_INNER_ROWS) {
            m.rows = Math.max(3, Math.min(6, Math.max(inner + 2, cfg.rows())));
            int row = center(m, inputs, 1);
            if (divider) for (int col = 1; col <= PER_ROW; col++) m.frame.add(row * 9 + col);
            center(m, buttons, divider ? row + 1 : row);
        } else {
            List<Entry> flow = new ArrayList<>(inputs);
            flow.addAll(buttons);
            int perPage = PER_ROW * MAX_INNER_ROWS;
            m.rows = 6;
            m.pages = (int) Math.ceil(flow.size() / (double) perPage);
            m.page = Math.max(0, Math.min(m.page, m.pages - 1));
            List<Entry> slice = flow.subList(m.page * perPage, Math.min(flow.size(), (m.page + 1) * perPage));
            for (int i = 0; i < slice.size(); i++) m.slots.put((1 + i / PER_ROW) * 9 + 1 + i % PER_ROW, slice.get(i));
            if (m.page > 0) m.slots.put(5 * 9 + 3, new Entry(null, false, -1));
            if (m.page < m.pages - 1) m.slots.put(5 * 9 + 5, new Entry(null, false, 1));
        }
        m.info = 4;
        if (exit != null) m.slots.put((m.rows - 1) * 9 + 4, exit);
        for (int slot = 0; slot < m.rows * 9; slot++) {
            int row = slot / 9, col = slot % 9;
            if ((row == 0 || row == m.rows - 1 || col == 0 || col == 8) && !m.slots.containsKey(slot) && slot != m.info) m.frame.add(slot);
        }
    }

    /** Rows of up to 7, each centered. @return the next free row. */
    private static int center(Menu m, List<Entry> entries, int row) {
        for (int i = 0; i < entries.size(); i += PER_ROW, row++) {
            List<Entry> chunk = entries.subList(i, Math.min(entries.size(), i + PER_ROW));
            for (int j = 0; j < chunk.size(); j++) m.slots.put(row * 9 + 1 + (PER_ROW - chunk.size()) / 2 + j, chunk.get(j));
        }
        return row;
    }

    private static void manual(Menu m, List<Entry> buttons, Entry exit, int rows) {
        List<Entry> all = new ArrayList<>(buttons), rest = new ArrayList<>();
        if (exit != null) all.add(exit);
        int max = all.size() - 1;
        for (Entry e : all) max = Math.max(max, ((Button) e.part()).slot());
        m.rows = Math.max(1, Math.min(6, rows > 0 ? rows : (int) Math.ceil((max + 1) / 9.0)));
        for (Entry e : all) {
            int slot = ((Button) e.part()).slot();
            if (slot >= 0 && slot < m.rows * 9 && !m.slots.containsKey(slot)) m.slots.put(slot, e); else rest.add(e);
        }
        int next = 0;
        for (Entry e : rest) {
            while (next < m.rows * 9 && m.slots.containsKey(next)) next++;
            if (next < m.rows * 9) m.slots.put(next++, e);
        }
        if (!m.slots.containsKey(4)) m.info = 4;
    }

    // ================================================================ items

    private void fill(Player p, Menu m) {
        Inventory inv = m.inventory;
        inv.clear();
        ItemStack pane = Util.item("GRAY_STAINED_GLASS_PANE", Material.GLASS_PANE, Component.text(" "), null, null, null);
        m.frame.forEach(slot -> inv.setItem(slot, pane));
        if (m.info >= 0) inv.setItem(m.info, info(p, m));
        m.slots.forEach((slot, e) -> inv.setItem(slot, e.nav() != 0 ? nav(e.nav(), m) : e.part() instanceof Button b ? button(p, b, e.locked(), m.state.values) : input(p, (Input) e.part(), m.state.values)));
    }

    private Component line(Player p, String raw, Map<String, String> values) { return Util.noItalic(plugin.manager().comp(p, raw, values)); }
    private Component msg(Player p, String key, String... kv) { return Util.noItalic(plugin.config().comp(p, key, kv)); }

    private ItemStack info(Player p, Menu m) {
        State st = m.state;
        List<Component> lore = new ArrayList<>();
        if (st.error != null) { lore.add(Util.noItalic(st.error)); lore.add(Component.empty()); }
        for (Part part : st.cfg.body()) {
            String text = part instanceof Msg x ? x.text() : part instanceof Item i ? i.desc() : "";
            if (!text.isBlank()) for (String l : text.split("\n")) lore.add(line(p, l, st.values));
        }
        if (m.pages > 1) { lore.add(Component.empty()); lore.add(pageInfo(m)); }
        return Util.item("BOOK", Material.PAPER, line(p, st.cfg.title(), st.values), lore, null, null);
    }

    private Component pageInfo(Menu m) { return msg(m.player, "legacy-page-info", "page", String.valueOf(m.page + 1), "pages", String.valueOf(m.pages)); }

    private ItemStack nav(int dir, Menu m) {
        return Util.item("ARROW", Material.PAPER, msg(m.player, dir < 0 ? "legacy-prev" : "legacy-next"), List.of(pageInfo(m)), null, null);
    }

    private ItemStack button(Player p, Button b, boolean locked, Map<String, String> values) {
        List<Component> lore = new ArrayList<>();
        if (!b.tooltip().isBlank()) for (String l : b.tooltip().split("\n")) lore.add(line(p, l, values));
        if (locked) lore.add(line(p, b.view().deny().isBlank() ? plugin.config().raw(p, "requirement-failed") : b.view().deny(), values));
        return Util.item(locked ? "BARRIER" : b.icon(), b.id().equals(DialogConfig.EXIT) ? Material.BARRIER : Material.PAPER,
                line(p, b.label(), values), lore, locked ? null : b.cmd(), locked ? null : b.model());
    }

    private ItemStack input(Player p, Input in, Map<String, String> values) {
        String v = values.getOrDefault(in.key(), "");
        List<Component> lore = new ArrayList<>();
        String icon = "PAPER";
        if (in instanceof Text t) {
            lore.add(value(p, v));
            if (!t.hint().isBlank()) lore.add(Util.noItalic(Component.text(t.hint(), TextColor.color(0x8892B0))));
            lore.add(msg(p, "legacy-click-type"));
        } else if (in instanceof Slider s) {
            icon = "REPEATER";
            lore.add(value(p, v));
            lore.add(msg(p, "legacy-slider-range", "min", num(s.min()), "max", num(s.max())));
            lore.add(msg(p, "legacy-slider-hint", "a", num(s.step())));
            lore.add(msg(p, "legacy-slider-hint2", "b", num(s.step() * 10), "c", num(s.step() * 100)));
        } else if (in instanceof Toggle) {
            boolean on = Boolean.parseBoolean(v);
            icon = on ? "LIME_DYE" : "GRAY_DYE";
            lore.add(msg(p, on ? "legacy-toggle-on" : "legacy-toggle-off"));
            lore.add(msg(p, "legacy-toggle-hint"));
        } else {
            icon = "COMPASS";
            for (Opt o : ((Drop) in).options()) lore.add(msg(p, o.id().equals(v) ? "legacy-option-selected" : "legacy-option", "option_raw", plugin.manager().fmt(p, o.display(), values)));
            lore.add(msg(p, "legacy-dropdown-hint"));
        }
        return Util.item(icon, Material.PAPER, line(p, in.label(), values), lore, null, null);
    }

    private Component value(Player p, String v) { return v.isEmpty() ? msg(p, "legacy-input-empty") : msg(p, "legacy-input-value", "value", v); }
    private static String num(float f) { return f == Math.rint(f) ? String.valueOf((long) f) : String.valueOf(f); }

    // ================================================================ clicks

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);   // nothing can ever be taken out of / put into a dialog GUI
        if (e.getClickedInventory() == null || e.getClickedInventory().getHolder() != m || !(e.getWhoClicked() instanceof Player p)) return;
        Entry entry = m.slots.get(e.getSlot());
        if (entry == null) return;
        if (entry.nav() != 0) {
            m.page += entry.nav();
            Util.sound(p, plugin.config().settings(), "click");
            layout(p, m);
            fill(p, m);
        } else if (entry.part() instanceof Button b) {
            DialogConfig cfg = plugin.config().dialog(m.state.cfg.id());
            Map<String, String> values = new HashMap<>(m.state.values);
            plugin.sched().entity(p, () -> { p.closeInventory(); if (cfg != null) plugin.manager().submit(p, cfg, b.id(), values); });
        } else {
            edit(p, m, (Input) entry.part(), e.getClick());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    private void edit(Player p, Menu m, Input in, ClickType click) {
        Map<String, String> values = m.state.values;
        String key = in.key();
        if (in instanceof Text t) {
            plugin.sched().entity(p, () -> prompt(p, m.state, t, m.page));
            return;
        }
        if (in instanceof Toggle) {
            values.put(key, String.valueOf(!Boolean.parseBoolean(values.get(key))));
        } else if (in instanceof Slider s) {
            // Left +1 / Right -1, Shift+Left +10 / Shift+Right -10, Q +100 / Ctrl+Q -100 (times the step)
            int times = switch (click) { case LEFT -> 1; case RIGHT -> -1; case SHIFT_LEFT -> 10; case SHIFT_RIGHT -> -10; case DROP -> 100; case CONTROL_DROP -> -100; default -> 0; };
            if (times == 0) return;
            float cur;
            try { cur = Float.parseFloat(values.getOrDefault(key, "0")); } catch (NumberFormatException ex) { cur = s.min(); }
            values.put(key, num(Math.max(s.min(), Math.min(s.max(), cur + times * s.step()))));
        } else {
            Drop d = (Drop) in;
            int size = d.options().size(), at = 0;
            for (int i = 0; i < size; i++) if (d.options().get(i).id().equals(values.get(key))) at = i;
            values.put(key, d.options().get((click.isRightClick() ? at - 1 + size : at + 1) % size).id());
        }
        Util.sound(p, plugin.config().settings(), "click");
        fill(p, m);
    }

    // ================================================================ chat prompt

    private void prompt(Player p, State st, Text input, int page) {
        Prompt prompt = new Prompt(st, input, page);
        prompts.put(p.getUniqueId(), prompt);
        p.closeInventory();
        plugin.config().send(p, "prompt-input", "label", Util.plain(input.label()), "hint", input.hint());
        plugin.sched().entityDelayed(p, PROMPT_TICKS, () -> {
            if (prompts.remove(p.getUniqueId(), prompt)) { plugin.config().send(p, "prompt-timeout"); render(p, st, page); }
        });
    }

    /** Captures the next chat line of a player with an open prompt, before any chat plugin formats it. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        Prompt prompt = prompts.get(p.getUniqueId());
        if (prompt == null) return;
        e.setCancelled(true);
        String raw = PlainTextComponentSerializer.plainText().serialize(e.message());
        plugin.sched().entity(p, () -> {
            if (!prompts.remove(p.getUniqueId(), prompt)) return;
            String text = raw.replaceAll("[\\p{Cntrl}§]", "").strip(), lower = text.toLowerCase(Locale.ROOT);
            if (lower.equals("cancel") || lower.equals("huy") || lower.equals("hủy")) plugin.config().send(p, "prompt-cancelled");
            else prompt.state().values.put(prompt.input().key(), text.substring(0, Math.min(text.length(), prompt.input().max())));
            render(p, prompt.state(), prompt.page());
        });
    }
}
