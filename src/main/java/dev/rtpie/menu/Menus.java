package dev.rtpie.menu;

import dev.rtpie.RTPiePlugin;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** The menus of the menus folder, by the names of their files. */
public final class Menus implements Listener {

    /** The one that /rtp menu opens. */
    public static final String MAIN = "rtp";
    /** The one that /rtpie worlds opens. */
    public static final String WORLDS = "worlds";

    private final RTPiePlugin plugin;
    private volatile Map<String, Layout> layouts = Map.of();
    /** Players whose click in a menu is not finished yet. */
    final Set<UUID> clicking = ConcurrentHashMap.newKeySet();

    public Menus(RTPiePlugin plugin) {
        this.plugin = plugin;
    }

    /** @param problems gets a line for everything that is wrong */
    public void use(Map<String, YamlConfiguration> files, List<String> problems) {
        Map<String, Layout> read = new TreeMap<>();
        files.forEach((name, yaml) -> {
            int before = problems.size();
            Layout layout = Layout.read(yaml, problems);
            for (String other : layout.opens()) {
                if (!files.containsKey(other.toLowerCase(Locale.ROOT))) problems.add("there is no menu called '" + other + "' for [menu]");
            }
            problems.subList(before, problems.size()).replaceAll(problem -> "menus/" + name + ".yml: " + problem);
            read.put(name, layout);
        });
        layouts = read;
    }

    /** Has to be called by the thread that owns the player. */
    public void open(Player player, String name) {
        Layout layout = layouts.get(name.toLowerCase(Locale.ROOT));
        if (layout == null) plugin.getLogger().warning("There is no menu called '" + name + "'.");
        else Menu.open(plugin, player, layout);
    }

    /** When the plugin stops, or players could take the items out. */
    public void closeAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (Bukkit.isOwnedByCurrentRegion(player) && Menu.isOpen(player)) player.closeInventory();
        }
    }

    @EventHandler
    void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder(false) instanceof Menu menu)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() == event.getInventory()) menu.click(event.getSlot(), event.getClick());
    }

    @EventHandler
    void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder(false) instanceof Menu) event.setCancelled(true);
    }
}
