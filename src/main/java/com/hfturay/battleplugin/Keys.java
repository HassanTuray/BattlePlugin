package com.hfturay.battleplugin;

import org.bukkit.NamespacedKey;

public final class Keys {
    private Keys() {}

    public static final NamespacedKey shikigamiOwner = new NamespacedKey(BattlePlugin.getInstance(), "owner");
    /** Marks a training dummy. */
    public static final NamespacedKey dummy = new NamespacedKey(BattlePlugin.getInstance(), "dummy");
}
