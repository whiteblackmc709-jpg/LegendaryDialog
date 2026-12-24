package com.legendarydialog;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * One way of showing a dialog: ModernNativeAdapter (Mojang Dialog API, loaded by reflection),
 * UniversalChestAdapter (chest GUI + chat input) or BedrockFloodgateAdapter (Cumulus forms). An adapter only draws
 * the dialog and hands typed values back to {@link DialogManager#submit}; adapters never reference each other.
 */
public interface DialogAdapter {

    /**
     * Call on the player's own thread.
     *
     * @param values initial value of every input (key -> value), already resolved by {@link DialogManager#defaults}
     * @param error  optional banner (validation / denied click), may be null
     */
    void openDialog(Player player, DialogConfig config, Map<String, String> values, Component error);

    default void closeDialog(Player player) { }

    /** After every (re)load; the native adapter warns when G / ESC registrations need a restart. */
    default void registerQuickActions(Collection<DialogConfig> configs) { }

    default boolean supportsNativeDialog() { return false; }

    /** Player left. */
    default void cleanup(UUID id) { }

    /** In-game editor (native adapter only). @return false when unsupported. */
    default boolean edit(Player player, String dialogId) { return false; }
}
