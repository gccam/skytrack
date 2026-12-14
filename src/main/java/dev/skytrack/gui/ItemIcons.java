package dev.skytrack.gui;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import dev.skytrack.data.SkyblockItem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ResolvableProfile;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Turns a {@link SkyblockItem} into a vanilla {@link ItemStack} to draw as its icon.
 * Hypixel's item data uses 1.8 Bukkit material names plus a "durability" data value,
 * so this maps those onto modern item IDs. Player heads get their skin texture, which
 * Minecraft downloads in the background the first time the head is drawn.
 * Stacks are built lazily on the render thread and cached.
 */
public final class ItemIcons {
    private static final Map<String, ItemStack> CACHE = new HashMap<>();

    /** 1.8 color data values 0-15 (wool, glass, clay, carpet). Dyes use the reverse order. */
    private static final String[] COLORS = {
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
    };
    private static final String[] DYES = {
            "ink_sac", "red_dye", "green_dye", "cocoa_beans", "lapis_lazuli", "purple_dye", "cyan_dye", "light_gray_dye",
            "gray_dye", "pink_dye", "lime_dye", "yellow_dye", "light_blue_dye", "magenta_dye", "orange_dye", "bone_meal"
    };
    private static final String[] WOODS = {"oak", "spruce", "birch", "jungle", "acacia", "dark_oak"};

    /** Plain renames from 1.8 names to modern IDs. */
    private static final Map<String, String> RENAMES = Map.ofEntries(
            Map.entry("WOOD_SPADE", "wooden_shovel"), Map.entry("STONE_SPADE", "stone_shovel"),
            Map.entry("IRON_SPADE", "iron_shovel"), Map.entry("GOLD_SPADE", "golden_shovel"),
            Map.entry("DIAMOND_SPADE", "diamond_shovel"), Map.entry("COPPER_SPADE", "copper_shovel"),
            Map.entry("IRON_BARDING", "iron_horse_armor"), Map.entry("GOLD_BARDING", "golden_horse_armor"),
            Map.entry("DIAMOND_BARDING", "diamond_horse_armor"),
            Map.entry("WOOD_STAIRS", "oak_stairs"), Map.entry("FENCE", "oak_fence"), Map.entry("FENCE_GATE", "oak_fence_gate"),
            Map.entry("BOAT", "oak_boat"), Map.entry("BED", "red_bed"), Map.entry("BOOK_AND_QUILL", "writable_book"),
            Map.entry("CARROT_STICK", "carrot_on_a_stick"), Map.entry("CLAY_BRICK", "brick"), Map.entry("BRICK", "bricks"),
            Map.entry("COBBLE_WALL", "cobblestone_wall"), Map.entry("COMMAND", "command_block"), Map.entry("DIODE", "repeater"),
            Map.entry("ENCHANTMENT_TABLE", "enchanting_table"), Map.entry("ENDER_PORTAL_FRAME", "end_portal_frame"),
            Map.entry("ENDER_STONE", "end_stone"), Map.entry("EXP_BOTTLE", "experience_bottle"),
            Map.entry("EXPLOSIVE_MINECART", "tnt_minecart"), Map.entry("EYE_OF_ENDER", "ender_eye"),
            Map.entry("FIREWORK", "firework_rocket"), Map.entry("FIREWORK_CHARGE", "firework_star"),
            Map.entry("GOLD_PLATE", "light_weighted_pressure_plate"), Map.entry("IRON_PLATE", "heavy_weighted_pressure_plate"),
            Map.entry("STONE_PLATE", "stone_pressure_plate"), Map.entry("WOOD_PLATE", "oak_pressure_plate"),
            Map.entry("GOLD_RECORD", "music_disc_13"), Map.entry("GREEN_RECORD", "music_disc_cat"),
            Map.entry("RECORD_3", "music_disc_blocks"), Map.entry("RECORD_4", "music_disc_chirp"),
            Map.entry("RECORD_5", "music_disc_far"), Map.entry("RECORD_6", "music_disc_mall"),
            Map.entry("RECORD_7", "music_disc_mellohi"), Map.entry("RECORD_8", "music_disc_stal"),
            Map.entry("RECORD_9", "music_disc_strad"), Map.entry("RECORD_10", "music_disc_ward"),
            Map.entry("RECORD_11", "music_disc_11"), Map.entry("RECORD_12", "music_disc_wait"),
            Map.entry("GRASS", "grass_block"), Map.entry("GRILLED_PORK", "cooked_porkchop"), Map.entry("PORK", "porkchop"),
            Map.entry("IRON_FENCE", "iron_bars"), Map.entry("LEASH", "lead"), Map.entry("MELON", "melon_slice"),
            Map.entry("MELON_BLOCK", "melon"), Map.entry("MOB_SPAWNER", "spawner"), Map.entry("MUSHROOM_SOUP", "mushroom_stew"),
            Map.entry("MYCEL", "mycelium"), Map.entry("NETHER_BRICK", "nether_bricks"), Map.entry("NETHER_BRICK_ITEM", "nether_brick"),
            Map.entry("NETHER_FENCE", "nether_brick_fence"), Map.entry("NETHER_STALK", "nether_wart"),
            Map.entry("PISTON_BASE", "piston"), Map.entry("PISTON_STICKY_BASE", "sticky_piston"),
            Map.entry("POWERED_MINECART", "furnace_minecart"), Map.entry("QUARTZ_ORE", "nether_quartz_ore"),
            Map.entry("RAILS", "rail"), Map.entry("RAW_BEEF", "beef"), Map.entry("RAW_CHICKEN", "chicken"),
            Map.entry("REDSTONE_COMPARATOR", "comparator"), Map.entry("REDSTONE_LAMP_OFF", "redstone_lamp"),
            Map.entry("REDSTONE_TORCH_ON", "redstone_torch"), Map.entry("SEEDS", "wheat_seeds"), Map.entry("SIGN", "oak_sign"),
            Map.entry("SMOOTH_STAIRS", "stone_brick_stairs"), Map.entry("SNOW_BALL", "snowball"),
            Map.entry("SPECKLED_MELON", "glistering_melon_slice"), Map.entry("STORAGE_MINECART", "chest_minecart"),
            Map.entry("SULPHUR", "gunpowder"), Map.entry("THIN_GLASS", "glass_pane"), Map.entry("TRAP_DOOR", "oak_trapdoor"),
            Map.entry("WATCH", "clock"), Map.entry("WATER_LILY", "lily_pad"), Map.entry("WEB", "cobweb"),
            Map.entry("WOOD_BUTTON", "oak_button"), Map.entry("WOOD_DOOR", "oak_door"), Map.entry("WORKBENCH", "crafting_table"),
            Map.entry("EMPTY_MAP", "map"), Map.entry("MAP", "filled_map"), Map.entry("HARD_CLAY", "terracotta"),
            Map.entry("YELLOW_FLOWER", "dandelion"), Map.entry("HUGE_MUSHROOM_1", "brown_mushroom_block"),
            Map.entry("HUGE_MUSHROOM_2", "red_mushroom_block"), Map.entry("MONSTER_EGG", "pig_spawn_egg")
    );

    private ItemIcons() {}

    /** The icon stack for an item, or {@link ItemStack#EMPTY} if no vanilla item fits. */
    public static ItemStack of(SkyblockItem item) {
        return CACHE.computeIfAbsent(item.id(), k -> withPackHooks(build(item), item));
    }

    /**
     * Forgets built icons. Called when the screen opens, so icons pick up resource packs
     * that loaded since (e.g. Hypixel's server pack after joining).
     */
    public static void clear() {
        CACHE.clear();
    }

    /**
     * Lets texture packs restyle the icon the same way they restyle the real item:
     * <ul>
     *   <li>Hypixel's own pack: items carry an {@code item_model}. We set it only if a loaded pack
     *       actually has that model, otherwise the icon would render as the missing-model checkerboard.</li>
     *   <li>ID-based (CIT) packs: they match the SkyBlock ID in custom data, so we add it in both the
     *       current ({@code id}) and older ({@code ExtraAttributes.id}) layouts.</li>
     * </ul>
     */
    private static ItemStack withPackHooks(ItemStack stack, SkyblockItem item) {
        if (stack.isEmpty()) return stack;
        if (item.itemModel() != null) {
            Identifier model = Identifier.tryParse(item.itemModel());
            if (model != null && hasItemModel(model)) {
                stack.set(DataComponents.ITEM_MODEL, model);
            }
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("id", item.id());
        CompoundTag extra = new CompoundTag();
        extra.putString("id", item.id());
        tag.put("ExtraAttributes", extra);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    /** True if some loaded resource pack defines this item model (assets/<ns>/items/<path>.json). */
    private static boolean hasItemModel(Identifier model) {
        Identifier file = model.withPath(p -> "items/" + p + ".json");
        return Minecraft.getInstance().getResourceManager().getResource(file).isPresent();
    }

    /** Any vanilla item by modern ID, for UI icons (e.g. "diamond_pickaxe"). */
    public static ItemStack vanilla(String modernId) {
        return CACHE.computeIfAbsent("minecraft:" + modernId,
                k -> lookup(modernId).map(ItemStack::new).orElse(ItemStack.EMPTY));
    }

    private static ItemStack build(SkyblockItem item) {
        String material = item.material() == null ? "" : item.material();
        int d = item.durability();

        if (material.equals("SKULL_ITEM")) {
            return head(item, d);
        }

        Optional<Item> base = lookup(variantId(material, d));
        if (base.isEmpty()) base = lookup(RENAMES.getOrDefault(material, ""));
        if (base.isEmpty()) base = lookup(material.toLowerCase(Locale.ROOT));
        if (base.isEmpty()) base = lookup(genericRename(material));
        if (base.isEmpty()) return ItemStack.EMPTY;

        ItemStack stack = new ItemStack(base.get());
        if (item.color() >= 0 && material.startsWith("LEATHER_")) {
            stack.set(DataComponents.DYED_COLOR, new DyedItemColor(item.color()));
        }
        if (item.glowing()) {
            stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
        return stack;
    }

    private static ItemStack head(SkyblockItem item, int d) {
        Item type = switch (d) {
            case 0 -> Items.SKELETON_SKULL;
            case 1 -> Items.WITHER_SKELETON_SKULL;
            case 2 -> Items.ZOMBIE_HEAD;
            case 4 -> Items.CREEPER_HEAD;
            case 5 -> Items.DRAGON_HEAD;
            default -> Items.PLAYER_HEAD;
        };
        ItemStack stack = new ItemStack(type);
        if (type == Items.PLAYER_HEAD && item.skinValue() != null) {
            PropertyMap props = new PropertyMap(ImmutableMultimap.of(
                    "textures", new Property("textures", item.skinValue(), item.skinSignature())));
            UUID uuid = UUID.nameUUIDFromBytes(item.skinValue().getBytes(StandardCharsets.UTF_8));
            stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(new GameProfile(uuid, "SkyTrack", props)));
        }
        return stack;
    }

    /** Materials whose 1.8 data value picks a different modern item. Returns "" when not a variant material. */
    private static String variantId(String material, int d) {
        int c = Math.floorMod(d, 16);
        return switch (material) {
            case "INK_SACK" -> DYES[c];
            case "WOOL" -> COLORS[c] + "_wool";
            case "CARPET" -> COLORS[c] + "_carpet";
            case "STAINED_CLAY" -> COLORS[c] + "_terracotta";
            case "STAINED_GLASS" -> COLORS[c] + "_stained_glass";
            case "STAINED_GLASS_PANE" -> COLORS[c] + "_stained_glass_pane";
            case "BANNER" -> COLORS[15 - c] + "_banner";
            case "LOG" -> WOODS[Math.min(d & 3, 3)] + "_log";
            case "LOG_2" -> WOODS[4 + Math.min(d & 1, 1)] + "_log";
            case "LEAVES" -> WOODS[Math.min(d & 3, 3)] + "_leaves";
            case "LEAVES_2" -> WOODS[4 + Math.min(d & 1, 1)] + "_leaves";
            case "SAPLING" -> WOODS[Math.min(d, 5)] + "_sapling";
            case "WOOD" -> WOODS[Math.min(d, 5)] + "_planks";
            case "WOOD_STEP" -> WOODS[Math.min(d, 5)] + "_slab";
            case "STEP" -> switch (d) {
                case 1 -> "sandstone_slab"; case 3 -> "cobblestone_slab"; case 4 -> "brick_slab";
                case 5 -> "stone_brick_slab"; case 6 -> "nether_brick_slab"; case 7 -> "quartz_slab";
                default -> "smooth_stone_slab";
            };
            case "RED_ROSE" -> switch (d) {
                case 1 -> "blue_orchid"; case 2 -> "allium"; case 3 -> "azure_bluet"; case 4 -> "red_tulip";
                case 5 -> "orange_tulip"; case 6 -> "white_tulip"; case 7 -> "pink_tulip"; case 8 -> "oxeye_daisy";
                default -> "poppy";
            };
            case "DOUBLE_PLANT" -> switch (d) {
                case 1 -> "lilac"; case 2 -> "tall_grass"; case 3 -> "large_fern"; case 4 -> "rose_bush"; case 5 -> "peony";
                default -> "sunflower";
            };
            case "LONG_GRASS" -> switch (d) { case 0 -> "dead_bush"; case 2 -> "fern"; default -> "short_grass"; };
            case "RAW_FISH" -> switch (d) { case 1 -> "salmon"; case 2 -> "tropical_fish"; case 3 -> "pufferfish"; default -> "cod"; };
            case "COOKED_FISH" -> d == 1 ? "cooked_salmon" : "cooked_cod";
            case "STONE" -> switch (d) {
                case 1 -> "granite"; case 2 -> "polished_granite"; case 3 -> "diorite"; case 4 -> "polished_diorite";
                case 5 -> "andesite"; case 6 -> "polished_andesite"; default -> "stone";
            };
            case "SAND" -> d == 1 ? "red_sand" : "sand";
            case "DIRT" -> switch (d) { case 1 -> "coarse_dirt"; case 2 -> "podzol"; default -> "dirt"; };
            case "SANDSTONE" -> switch (d) { case 1 -> "chiseled_sandstone"; case 2 -> "cut_sandstone"; default -> "sandstone"; };
            case "RED_SANDSTONE" -> switch (d) { case 1 -> "chiseled_red_sandstone"; case 2 -> "cut_red_sandstone"; default -> "red_sandstone"; };
            case "SMOOTH_BRICK" -> switch (d) {
                case 1 -> "mossy_stone_bricks"; case 2 -> "cracked_stone_bricks"; case 3 -> "chiseled_stone_bricks"; default -> "stone_bricks";
            };
            case "PRISMARINE" -> switch (d) { case 1 -> "prismarine_bricks"; case 2 -> "dark_prismarine"; default -> "prismarine"; };
            case "QUARTZ_BLOCK" -> switch (d) { case 1 -> "chiseled_quartz_block"; case 2 -> "quartz_pillar"; default -> "quartz_block"; };
            case "GOLDEN_APPLE" -> d == 1 ? "enchanted_golden_apple" : "golden_apple";
            case "SPONGE" -> d == 1 ? "wet_sponge" : "sponge";
            case "COAL" -> d == 1 ? "charcoal" : "coal";
            default -> "";
        };
    }

    /** Pattern renames: GOLD_X -> golden_x, X_ITEM -> x, BIRCH_WOOD_STAIRS -> birch_stairs. */
    private static String genericRename(String material) {
        String m = material.toLowerCase(Locale.ROOT);
        if (m.startsWith("gold_")) return "golden_" + m.substring(5);
        if (m.startsWith("wood_")) return "wooden_" + m.substring(5);
        if (m.endsWith("_item")) return m.substring(0, m.length() - 5);
        if (m.endsWith("_wood_stairs")) return m.replace("_wood_stairs", "_stairs");
        return "";
    }

    private static Optional<Item> lookup(String modernId) {
        if (modernId == null || modernId.isEmpty()) return Optional.empty();
        Identifier id = Identifier.tryParse("minecraft:" + modernId);
        if (id == null) return Optional.empty();
        return BuiltInRegistries.ITEM.getOptional(id).filter(i -> i != Items.AIR);
    }
}
