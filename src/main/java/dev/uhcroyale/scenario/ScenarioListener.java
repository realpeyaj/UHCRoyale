package dev.uhcroyale.scenario;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.world.OreBoostPopulator;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.world.WorldInitEvent;
import org.bukkit.inventory.EnchantingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public final class ScenarioListener implements Listener {

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final ScenarioManager scenarioManager;
    private final OreBoostPopulator oreBoostPopulator;
    private final NamespacedKey autoLapisKey;

    public ScenarioListener(UHCRoyale plugin, MatchEngine matchEngine, ScenarioManager scenarioManager) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.scenarioManager = scenarioManager;
        this.oreBoostPopulator = new OreBoostPopulator(scenarioManager);
        this.autoLapisKey = new NamespacedKey(plugin, "auto_lapis");
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onWorldInit(WorldInitEvent event) {
        World world = event.getWorld();
        if (world.getEnvironment() != World.Environment.NORMAL) {
            return;
        }
        String prefix = plugin.pluginConfig().worlds().matchWorldPrefix();
        if (world.getName().startsWith(prefix) && !world.getPopulators().contains(oreBoostPopulator)) {
            world.getPopulators().add(oreBoostPopulator);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!matchEngine.isMatchWorld(block.getWorld())) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack tool = player.getInventory().getItemInMainHand();
        if (tool.containsEnchantment(Enchantment.SILK_TOUCH)) {
            return;
        }

        Material type = block.getType();
        var rules = plugin.pluginConfig().rules();
        Location dropLoc = block.getLocation().add(0.5, 0.5, 0.5);

        if ((type == Material.EMERALD_ORE || type == Material.DEEPSLATE_EMERALD_ORE) && rules.emeraldBookDrops()) {
            if (block.getDrops(tool, player).isEmpty()) {
                return;
            }
            event.setDropItems(false);
            block.getWorld().dropItemNaturally(dropLoc, randomTierOneBook());
            return;
        }

        if ((type == Material.LAPIS_ORE || type == Material.DEEPSLATE_LAPIS_ORE)
            && rules.lapisExpOre() && scenarioManager.isActive(Scenario.AUTO_LAPIS)) {
            if (block.getDrops(tool, player).isEmpty()) {
                return;
            }
            event.setDropItems(false);
            event.setExpToDrop(0);
            int xp = ThreadLocalRandom.current().nextInt(12, 17);
            block.getWorld().spawn(dropLoc, ExperienceOrb.class, orb -> orb.setExperience(xp));
            block.getWorld().dropItemNaturally(dropLoc, new ItemStack(Material.EXPERIENCE_BOTTLE, 1));
            return;
        }

        boolean isGoldOre = type == Material.GOLD_ORE || type == Material.DEEPSLATE_GOLD_ORE;
        int bonusGold = (isGoldOre && rules.goldBonusDropChance() > 0.0
            && ThreadLocalRandom.current().nextDouble() < rules.goldBonusDropChance()) ? 1 : 0;

        if (scenarioManager.isActive(Scenario.CUTCLEAN)) {
            Material smelted = smeltedOre(type);
            if (smelted != null) {
                var naturalDrops = block.getDrops(tool, player);
                if (naturalDrops.isEmpty()) {
                    return;
                }
                int amount = 0;
                for (ItemStack drop : naturalDrops) {
                    amount += drop.getAmount();
                }
                event.setDropItems(false);
                event.setExpToDrop(0);
                block.getWorld().dropItemNaturally(dropLoc, new ItemStack(smelted, Math.max(1, amount) + bonusGold));
                block.getWorld().spawn(dropLoc, ExperienceOrb.class, orb -> orb.setExperience(2));
            }
        } else if (bonusGold > 0 && !block.getDrops(tool, player).isEmpty()) {
            block.getWorld().dropItemNaturally(dropLoc, new ItemStack(Material.RAW_GOLD, bonusGold));
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof Player) {
            return;
        }
        if (!matchEngine.isMatchWorld(event.getEntity().getWorld()) || !scenarioManager.isActive(Scenario.CUTCLEAN)) {
            return;
        }
        List<ItemStack> drops = event.getDrops();
        for (int i = 0; i < drops.size(); i++) {
            ItemStack stack = drops.get(i);
            Material cooked = cookedFood(stack.getType());
            if (cooked != null) {
                drops.set(i, new ItemStack(cooked, stack.getAmount()));
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) {
            return;
        }
        boolean inMatch = matchEngine.isMatchWorld(player.getWorld());
        if (event.getRecipe() instanceof Keyed keyed
            && keyed.getKey().equals(plugin.lightAppleRecipeKey())) {
            if (!inMatch || !scenarioManager.isActive(Scenario.LIGHT_APPLE)) {
                event.getInventory().setResult(null);
            }
            return;
        }
        if (!inMatch) {
            return;
        }
        ItemStack result = event.getInventory().getResult();
        if (result == null) {
            return;
        }
        if (scenarioManager.isActive(Scenario.BOWLESS)
            && (result.getType() == Material.BOW || result.getType() == Material.CROSSBOW)) {
            event.getInventory().setResult(null);
            return;
        }
        if (!scenarioManager.isActive(Scenario.HASTEYBOYS) || !isHasteyTool(result.getType())) {
            return;
        }
        event.getInventory().setResult(applyTierHasteyEnchants(result));
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPrepareSmithing(PrepareSmithingEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) {
            return;
        }
        if (!matchEngine.isMatchWorld(player.getWorld()) || !scenarioManager.isActive(Scenario.HASTEYBOYS)) {
            return;
        }
        ItemStack result = event.getResult();
        if (result == null || !isHasteyTool(result.getType())) {
            return;
        }
        event.setResult(applyTierHasteyEnchants(result));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBowShoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (!matchEngine.isMatchWorld(player.getWorld()) || !scenarioManager.isActive(Scenario.BOWLESS)) {
            return;
        }
        event.setCancelled(true);
        plugin.messages().send(player, "scenarios.bowless-blocked");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) {
            return;
        }
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (matchEngine.isMatchWorld(player.getWorld())
            && matchEngine.phase().isActiveMatch()
            && scenarioManager.isActive(Scenario.NO_FALL)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEnchantOpen(InventoryOpenEvent event) {
        if (!(event.getInventory() instanceof EnchantingInventory inv)) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (!matchEngine.isMatchWorld(player.getWorld()) || !scenarioManager.isActive(Scenario.AUTO_LAPIS)) {
            return;
        }
        if (inv.getSecondary() == null || inv.getSecondary().getType().isAir()) {
            inv.setSecondary(createAutoLapis());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEnchantClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory() instanceof EnchantingInventory inv)) {
            return;
        }
        if (!isAutoLapis(inv.getSecondary())) {
            return;
        }
        if (event.getRawSlot() == 1 || isAutoLapis(event.getCurrentItem()) || isAutoLapis(event.getCursor())) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == InventoryAction.COLLECT_TO_CURSOR
            && event.getCursor() != null
            && event.getCursor().getType() == Material.LAPIS_LAZULI) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEnchantDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory() instanceof EnchantingInventory inv
            && isAutoLapis(inv.getSecondary())
            && event.getRawSlots().contains(1)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnchantItem(EnchantItemEvent event) {
        if (!(event.getInventory() instanceof EnchantingInventory inv)) {
            return;
        }
        if (!isAutoLapis(inv.getSecondary())) {
            return;
        }
        Player enchanter = event.getEnchanter();
        enchanter.getScheduler().run(plugin, task -> {
            if (enchanter.isOnline() && enchanter.getOpenInventory().getTopInventory() == inv) {
                inv.setSecondary(createAutoLapis());
            }
        }, null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEnchantClose(InventoryCloseEvent event) {
        if (event.getInventory() instanceof EnchantingInventory inv && isAutoLapis(inv.getSecondary())) {
            inv.setSecondary(null);
        }
    }

    private ItemStack createAutoLapis() {
        ItemStack stack = new ItemStack(Material.LAPIS_LAZULI, 64);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(autoLapisKey, PersistentDataType.BYTE, (byte) 1);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private boolean isAutoLapis(ItemStack stack) {
        if (stack == null || stack.getType() != Material.LAPIS_LAZULI || !stack.hasItemMeta()) {
            return false;
        }
        return stack.getItemMeta().getPersistentDataContainer().has(autoLapisKey, PersistentDataType.BYTE);
    }

    private static Material smeltedOre(Material type) {
        return switch (type) {
            case IRON_ORE, DEEPSLATE_IRON_ORE -> Material.IRON_INGOT;
            case GOLD_ORE, DEEPSLATE_GOLD_ORE -> Material.GOLD_INGOT;
            case COPPER_ORE, DEEPSLATE_COPPER_ORE -> Material.COPPER_INGOT;
            default -> null;
        };
    }

    private static Material cookedFood(Material type) {
        return switch (type) {
            case BEEF -> Material.COOKED_BEEF;
            case PORKCHOP -> Material.COOKED_PORKCHOP;
            case CHICKEN -> Material.COOKED_CHICKEN;
            case MUTTON -> Material.COOKED_MUTTON;
            case RABBIT -> Material.COOKED_RABBIT;
            case POTATO -> Material.BAKED_POTATO;
            default -> null;
        };
    }

    private static ItemStack applyTierHasteyEnchants(ItemStack result) {
        String name = result.getType().name();
        int effLevel;
        int unbrLevel;
        if (name.startsWith("NETHERITE_")) {
            effLevel = 5;
            unbrLevel = 3;
        } else if (name.startsWith("DIAMOND_")) {
            effLevel = 4;
            unbrLevel = 2;
        } else if (name.startsWith("IRON_") || name.startsWith("GOLDEN_")) {
            effLevel = 3;
            unbrLevel = 1;
        } else {
            effLevel = 2;
            unbrLevel = 1;
        }
        ItemStack enchanted = result.clone();
        if (enchanted.getEnchantmentLevel(Enchantment.EFFICIENCY) < effLevel) {
            enchanted.addUnsafeEnchantment(Enchantment.EFFICIENCY, effLevel);
        }
        if (enchanted.getEnchantmentLevel(Enchantment.UNBREAKING) < unbrLevel) {
            enchanted.addUnsafeEnchantment(Enchantment.UNBREAKING, unbrLevel);
        }
        return enchanted;
    }

    private static ItemStack randomTierOneBook() {
        int roll = ThreadLocalRandom.current().nextInt(5);
        Enchantment ench;
        int level;
        switch (roll) {
            case 0 -> { ench = Enchantment.SHARPNESS; level = 1; }
            case 1 -> { ench = Enchantment.PROTECTION; level = 1; }
            case 2 -> { ench = Enchantment.POWER; level = 1; }
            case 3 -> { ench = Enchantment.EFFICIENCY; level = 2; }
            default -> { ench = Enchantment.UNBREAKING; level = 1; }
        }
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK, 1);
        if (book.getItemMeta() instanceof EnchantmentStorageMeta meta) {
            meta.addStoredEnchant(ench, level, true);
            book.setItemMeta(meta);
        }
        return book;
    }

    private static boolean isHasteyTool(Material type) {
        String name = type.name();
        return name.endsWith("_PICKAXE") || name.endsWith("_AXE") || name.endsWith("_SHOVEL") || name.endsWith("_HOE");
    }
}
