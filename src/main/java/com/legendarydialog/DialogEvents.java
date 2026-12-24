package com.legendarydialog;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

/** Public events. Both are fired on the player's own thread. */
public final class DialogEvents {

    private DialogEvents() { }

    private abstract static class Base extends Event implements Cancellable {
        final Player player;
        final String dialogId;
        private boolean cancelled;

        Base(Player player, String dialogId) {
            this.player = player;
            this.dialogId = dialogId;
        }

        public Player getPlayer() { return player; }
        public String getDialogId() { return dialogId; }
        @Override public boolean isCancelled() { return cancelled; }
        @Override public void setCancelled(boolean cancel) { cancelled = cancel; }
    }

    /** Right before a dialog is shown, on every platform. */
    public static final class Open extends Base {
        private static final HandlerList HANDLERS = new HandlerList();

        public Open(Player player, String dialogId) { super(player, dialogId); }
        @Override public @NotNull HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    /** A button was pressed: after input normalisation, before validation and actions. Cancel to stop. */
    public static final class Submit extends Base {
        private static final HandlerList HANDLERS = new HandlerList();
        private final String buttonId;
        private final Map<String, String> inputs;

        public Submit(Player player, String dialogId, String buttonId, Map<String, String> inputs) {
            super(player, dialogId);
            this.buttonId = buttonId;
            this.inputs = Map.copyOf(inputs);
        }

        public String getButtonId() { return buttonId; }
        public Map<String, String> getInputs() { return inputs; }
        @Override public @NotNull HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }
}
