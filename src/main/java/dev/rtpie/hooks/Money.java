package dev.rtpie.hooks;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

/** The economy, through Vault. Only touched when Vault is installed. */
public record Money(Economy economy) {

    /** Looked up every time, because an economy plugin can start after RTPie. Null if there is none. */
    public static @Nullable Money find() {
        Economy economy = Bukkit.getServicesManager().load(Economy.class);
        return economy == null ? null : new Money(economy);
    }

    public boolean has(OfflinePlayer player, double amount) {
        return economy.has(player, amount);
    }

    public boolean withdraw(OfflinePlayer player, double amount) {
        return economy.withdrawPlayer(player, amount).transactionSuccess();
    }

    public void deposit(OfflinePlayer player, double amount) {
        economy.depositPlayer(player, amount);
    }

    public String format(double amount) {
        return economy.format(amount);
    }
}
