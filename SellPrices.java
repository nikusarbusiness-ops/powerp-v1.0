package de.power.eco;

import org.bukkit.Material;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Automatische Verkaufswerte fuer (praktisch) alle Items des Spiels.
 *
 * <p>Die Zahlen sind "Shop-Werte" auf derselben Skala wie der Geld-Shop (Diamant = 160, Eisenbarren = 18,
 * Cobblestone = 1). Der tatsaechliche /sell-Preis ist dieser Wert mal {@code sell-ratio} (Standard 0.4), damit
 * Kaufen + Verkaufen nie Gewinn bringt. Gebaute Items (Treppen, Tueren, Werkzeuge ...) werden aus dem Wert ihrer
 * Zutaten abgeleitet und liegen nie ueber diesen. Items, die nicht erspielbar sind (Command Blocks, Spawn Eggs ...),
 * sind nicht verkaufbar.</p>
 *
 * <p>Es werden bewusst nur Namen (Strings) benutzt, keine Material-Konstanten: Das Plugin laeuft dadurch auf jeder
 * 1.21.x-Version, auch wenn einzelne Items dort (noch) nicht existieren. Eigene Preise stehen weiterhin in
 * moneyshop.yml (Abschnitt "sell:") und haben immer Vorrang.</p>
 */
public final class SellPrices {

    /** Wert fuer erspielbare Items, die keine Regel trifft (z.B. Blumen, Deko). */
    private static final double DEFAULT = 2.0;

    private static final Map<String, Double> EXPLICIT = new HashMap<>();
    private static final Map<String, Double> TIER = new HashMap<>();
    private static final Map<String, int[]> GEAR = new HashMap<>();

    private static final String[] COLORS = {
            "LIGHT_BLUE", "LIGHT_GRAY", "WHITE", "ORANGE", "MAGENTA", "YELLOW", "LIME", "PINK", "GRAY",
            "CYAN", "PURPLE", "BLUE", "BROWN", "GREEN", "RED", "BLACK"};

    private static final String[] RARE_TRIMS = {"VEX", "SILENCE", "WARD", "SPIRE", "EYE", "RIB", "SNOUT"};

    static {
        // ---- Werkzeug-/Ruestungsmaterial: Wert pro Barren/Material
        TIER.put("WOODEN", 1.0);
        TIER.put("STONE", 1.0);
        TIER.put("COPPER", 6.0);
        TIER.put("IRON", 18.0);
        TIER.put("GOLDEN", 30.0);
        TIER.put("DIAMOND", 160.0);
        TIER.put("NETHERITE", 160.0);   // Diamant-Version + 1 Netherite-Barren (siehe gear())
        TIER.put("LEATHER", 6.0);
        TIER.put("CHAINMAIL", 27.0);
        // ---- {Materialeinheiten, Stoecke}
        GEAR.put("PICKAXE", new int[]{3, 2});
        GEAR.put("AXE", new int[]{3, 2});
        GEAR.put("SWORD", new int[]{2, 1});
        GEAR.put("SHOVEL", new int[]{1, 2});
        GEAR.put("HOE", new int[]{2, 2});
        GEAR.put("SPEAR", new int[]{2, 1});
        GEAR.put("HELMET", new int[]{5, 0});
        GEAR.put("CHESTPLATE", new int[]{8, 0});
        GEAR.put("LEGGINGS", new int[]{7, 0});
        GEAR.put("BOOTS", new int[]{4, 0});
        GEAR.put("HORSE_ARMOR", new int[]{7, 0});
        GEAR.put("NAUTILUS_ARMOR", new int[]{7, 0});

        put(
                // ---- Steine & Baublöcke (Basis fuer Stufen, Treppen, Mauern)
                "COBBLESTONE=1,STONE=2,MOSSY_COBBLESTONE=4,STONE_BRICKS=3,MOSSY_STONE_BRICKS=5,BRICKS=8,SANDSTONE=4,RED_SANDSTONE=4,"
              + "SMOOTH_STONE=3,SMOOTH_SANDSTONE=5,SMOOTH_RED_SANDSTONE=5,NETHER_BRICKS=3,RED_NETHER_BRICKS=5,QUARTZ_BLOCK=14,"
              + "SMOOTH_QUARTZ=15,CHISELED_QUARTZ_BLOCK=15,QUARTZ_PILLAR=15,QUARTZ_BRICKS=15,PRISMARINE=12,PRISMARINE_BRICKS=15,"
              + "DARK_PRISMARINE=20,PURPUR_BLOCK=12,PURPUR_PILLAR=12,END_STONE_BRICKS=9,BLACKSTONE=2,POLISHED_BLACKSTONE=3,"
              + "POLISHED_BLACKSTONE_BRICKS=4,COBBLED_DEEPSLATE=2,DEEPSLATE=2,POLISHED_DEEPSLATE=3,DEEPSLATE_BRICKS=4,DEEPSLATE_TILES=4,"
              + "TUFF=2,POLISHED_TUFF=3,TUFF_BRICKS=4,MUD_BRICKS=6,PACKED_MUD=4,RESIN_BRICKS=40,RESIN_BLOCK=54,ANDESITE=2,DIORITE=2,GRANITE=2,"
              + "BASALT=2,SMOOTH_BASALT=3,CALCITE=4,DRIPSTONE_BLOCK=4,POINTED_DRIPSTONE=3,CHISELED_BOOKSHELF=10,"
              // ---- Bambus
              + "BAMBOO_BLOCK=9,STRIPPED_BAMBOO_BLOCK=9,BAMBOO_PLANKS=1,BAMBOO_MOSAIC=1.5,BAMBOO_SLAB=0.5,BAMBOO_STAIRS=1.5,"
              + "BAMBOO_MOSAIC_SLAB=0.75,BAMBOO_MOSAIC_STAIRS=2.2,BAMBOO_BUTTON=1,BAMBOO_PRESSURE_PLATE=2,"
              // ---- Erze & Rohstoffe
              + "COAL_ORE=7,COPPER_ORE=14,IRON_ORE=13,GOLD_ORE=24,REDSTONE_ORE=26,LAPIS_ORE=50,DIAMOND_ORE=165,EMERALD_ORE=85,"
              + "NETHER_GOLD_ORE=15,NETHER_QUARTZ_ORE=6,RAW_COPPER_BLOCK=45,RAW_IRON_BLOCK=108,RAW_GOLD_BLOCK=198,NETHERITE_BLOCK=16200,"
              + "BONE_BLOCK=27,DRIED_KELP_BLOCK=9,SCUTE=40,TURTLE_SCUTE=40,ARMADILLO_SCUTE=30,NAUTILUS_SHELL=60,HEART_OF_THE_SEA=1500,"
              + "ECHO_SHARD=250,DISC_FRAGMENT_5=40,BREEZE_ROD=30,HEAVY_CORE=1500,MACE=2500,TRIDENT=1500,ELYTRA=2000,DRAGON_EGG=5000,"
              + "DRAGON_HEAD=3000,WITHER_SKELETON_SKULL=800,SKELETON_SKULL=120,ZOMBIE_HEAD=120,CREEPER_HEAD=150,PIGLIN_HEAD=150,"
              + "CONDUIT=2000,RECOVERY_COMPASS=2000,LODESTONE=2200,WET_SPONGE=120,SNIFFER_EGG=300,TURTLE_EGG=60,DRIED_GHAST=100,"
              + "RABBIT_FOOT=40,RABBIT_HIDE=6,HONEYCOMB=10,HONEYCOMB_BLOCK=40,DRAGON_BREATH=100,FERMENTED_SPIDER_EYE=10,"
              + "GLISTERING_MELON_SLICE=40,CHORUS_FRUIT=6,POPPED_CHORUS_FRUIT=8,CHORUS_FLOWER=25,END_ROD=10,CLAY_BALL=2,BRICK=5,"
              + "NETHER_BRICK=2,RESIN_CLUMP=6,RESIN_BRICK=8,FLINT=2,STICK=0.5,PAPER=3,BOWL=1.5,GLASS_BOTTLE=4,"
              // ---- Essen (roh)
              + "BEEF=4,PORKCHOP=4,CHICKEN=2.5,MUTTON=2.5,RABBIT=2.5,COD=2.5,SALMON=4,TROPICAL_FISH=5,PUFFERFISH=8,"
              + "POISONOUS_POTATO=2.5,CARVED_PUMPKIN=6,JACK_O_LANTERN=8,SEA_PICKLE=6,GLOW_LICHEN=4,BEETROOT=2,"
              // ---- Pflanzen / Natur
              + "MYCELIUM=6,PODZOL=4,COARSE_DIRT=2,ROOTED_DIRT=3,SHORT_GRASS=1,GRASS=1,TALL_GRASS=1,FERN=1,LARGE_FERN=2,DEAD_BUSH=1,"
              + "SEAGRASS=1,LILY_PAD=3,VINE=2,MOSS_CARPET=3,PALE_MOSS_CARPET=3,PALE_MOSS_BLOCK=6,BIG_DRIPLEAF=6,SMALL_DRIPLEAF=4,"
              + "SPORE_BLOSSOM=30,HANGING_ROOTS=3,AZALEA=12,FLOWERING_AZALEA=15,SNOWBALL=0.5,SNOW=1,CACTUS_FLOWER=4,"
              + "OPEN_EYEBLOSSOM=12,CLOSED_EYEBLOSSOM=12,CREAKING_HEART=200,SCULK=4,SCULK_VEIN=3,SCULK_CATALYST=80,SCULK_SENSOR=60,"
              + "CALIBRATED_SCULK_SENSOR=110,SCULK_SHRIEKER=150,SMALL_AMETHYST_BUD=6,MEDIUM_AMETHYST_BUD=12,LARGE_AMETHYST_BUD=24,"
              + "AMETHYST_CLUSTER=40,TINTED_GLASS=30,GLASS_PANE=1.5,FROGLIGHT=120,OCHRE_FROGLIGHT=120,VERDANT_FROGLIGHT=120,PEARLESCENT_FROGLIGHT=120,"
              // ---- Gebautes / Technik (nicht im Shop)
              + "IRON_DOOR=36,IRON_TRAPDOOR=72,IRON_BARS=6,CHAIN=6,COPPER_DOOR=12,COPPER_TRAPDOOR=24,COPPER_BLOCK=54,CUT_COPPER=54,"
              + "CHISELED_COPPER=54,COPPER_GRATE=54,COPPER_BULB=47,COPPER_CHEST=56,COPPER_GOLEM_STATUE=100,COPPER_LANTERN=12,"
              + "COPPER_TORCH=4,COPPER_CHAIN=7,COPPER_BARS=2.5,HEAVY_WEIGHTED_PRESSURE_PLATE=36,LIGHT_WEIGHTED_PRESSURE_PLATE=60,"
              + "STONE_BUTTON=2,POLISHED_BLACKSTONE_BUTTON=3,POLISHED_BLACKSTONE_PRESSURE_PLATE=6,NETHER_BRICK_FENCE=3,NETHER_BRICK_WALL=3,"
              + "TNT_MINECART=55,CHEST_MINECART=33,FURNACE_MINECART=31,HOPPER_MINECART=85,MAP=20,WRITABLE_BOOK=25,ITEM_FRAME=8,"
              + "GLOW_ITEM_FRAME=12,PAINTING=10,ARMOR_STAND=18,LADDER=1.5,SCAFFOLDING=2,FIRE_CHARGE=12,COMPOSTER=6,CAULDRON=36,LOOM=8,"
              + "CARTOGRAPHY_TABLE=8,FLETCHING_TABLE=8,SMITHING_TABLE=40,STONECUTTER=22,BLAST_FURNACE=170,SMOKER=8,LECTERN=20,"
              + "JUKEBOX=170,BELL=150,CAMPFIRE=8,SOUL_CAMPFIRE=12,CARROT_ON_A_STICK=6,WARPED_FUNGUS_ON_A_STICK=8,BRUSH=25,"
              + "POWDER_SNOW_BUCKET=20,BUNDLE=22,CANDLE=8,TURTLE_HELMET=200,WOLF_ARMOR=180,"
              // ---- Smithing / Rares
              + "NETHERITE_UPGRADE_SMITHING_TEMPLATE=1200,MUSIC_DISC_PIGSTEP=400,MUSIC_DISC_OTHERSIDE=400,MUSIC_DISC_5=400,"
              + "MUSIC_DISC_RELIC=400,MUSIC_DISC_CREATOR=300,MUSIC_DISC_PRECIPICE=300,MUSIC_DISC_CREATOR_MUSIC_BOX=300");
    }

    private SellPrices() { }

    private static void put(String spec) {
        for (String part : spec.split(",")) {
            String[] kv = part.trim().split("=");
            if (kv.length != 2) continue;
            try { EXPLICIT.put(kv[0].trim(), Double.parseDouble(kv[1].trim())); }
            catch (NumberFormatException ignored) { }
        }
    }

    // ------------------------------------------------------------------ oeffentliche API

    /** Kann dieses Item ueberhaupt automatisch einen Preis bekommen? */
    public static boolean eligible(Material m) {
        return m != null && !m.isLegacy() && m.isItem() && !m.isAir() && !excluded(m.name());
    }

    /**
     * Shop-Wert (Skala wie im Geld-Shop) fuer das Item oder -1, wenn es nicht verkaufbar ist.
     * Ergebnis ist immer {@code > 0} oder {@code -1}.
     */
    public static double value(Material m) {
        if (!eligible(m)) return -1;
        double v = compute(m.name());
        return v > 0 ? v : -1;
    }

    // ------------------------------------------------------------------ Ausschluesse

    private static boolean excluded(String n) {
        if (n.endsWith("_SPAWN_EGG") || n.startsWith("INFESTED_") || n.startsWith("LEGACY_")) return true;
        return switch (n) {
            case "COMMAND_BLOCK", "CHAIN_COMMAND_BLOCK", "REPEATING_COMMAND_BLOCK", "COMMAND_BLOCK_MINECART",
                 "BARRIER", "LIGHT", "STRUCTURE_BLOCK", "STRUCTURE_VOID", "JIGSAW", "BEDROCK", "DEBUG_STICK",
                 "KNOWLEDGE_BOOK", "SPAWNER", "TRIAL_SPAWNER", "VAULT", "REINFORCED_DEEPSLATE", "END_PORTAL_FRAME",
                 "PETRIFIED_OAK_SLAB", "FARMLAND", "DIRT_PATH", "CHORUS_PLANT", "BUDDING_AMETHYST", "FROGSPAWN",
                 "SUSPICIOUS_SAND", "SUSPICIOUS_GRAVEL", "WRITTEN_BOOK", "FILLED_MAP", "ENCHANTED_BOOK", "POTION",
                 "SPLASH_POTION", "LINGERING_POTION", "TIPPED_ARROW", "PLAYER_HEAD", "TEST_BLOCK", "TEST_INSTANCE_BLOCK",
                 "OMINOUS_BOTTLE", "OMINOUS_TRIAL_KEY", "TRIAL_KEY", "FIREWORK_STAR", "SUSPICIOUS_STEW", "GOAT_HORN",
                 "WATER", "LAVA", "FIRE", "SOUL_FIRE", "BUBBLE_COLUMN", "AIR", "CAVE_AIR", "VOID_AIR" -> true;
            default -> false;
        };
    }

    // ------------------------------------------------------------------ Berechnung

    private static double compute(String n) {
        Double ex = EXPLICIT.get(n);
        if (ex != null) return ex;
        double v = family(n);
        return v > 0 ? v : DEFAULT;
    }

    private static double ofName(String name) {
        Material b = Material.matchMaterial(name);
        if (b == null || b.isLegacy() || !b.isItem() || b.isAir() || excluded(b.name())) return -1;
        return compute(b.name());
    }

    /** Wert eines abgeleiteten Items: Basis-Block (Name ohne Suffix) mal Faktor. */
    private static double derived(String n, String suffix, double factor) {
        String base = n.substring(0, n.length() - suffix.length());
        for (String cand : new String[]{base + "_BLOCK", base + "S", base + "_PLANKS", base}) {
            if (cand.equals(n)) continue;
            double v = ofName(cand);
            if (v > 0) return v * factor;
        }
        return DEFAULT;
    }

    private static String colorOf(String n) {
        for (String c : COLORS) if (n.startsWith(c + "_")) return c;
        return null;
    }

    private static double family(String n) {
        // --- Kupfer: Oxidation und Wachs aendern den Wert nicht
        for (String pre : new String[]{"WAXED_", "EXPOSED_", "WEATHERED_", "OXIDIZED_"}) {
            if (n.startsWith(pre)) {
                String rest = n.substring(pre.length());
                if (rest.equals("COPPER")) rest = "COPPER_BLOCK";
                double v = ofName(rest);
                return v > 0 ? v : DEFAULT;
            }
        }

        // --- Werkzeuge & Ruestung: Material-Stufe + Bauteil
        int us = n.indexOf('_');
        if (us > 0) {
            Double unit = TIER.get(n.substring(0, us));
            int[] gear = GEAR.get(n.substring(us + 1));
            if (unit != null && gear != null) {
                double v = gear[0] * unit + gear[1] * 0.5;
                if (n.startsWith("NETHERITE_")) v += 1800;
                return v;
            }
        }

        // --- Erze in der Tiefenschiefer-Variante
        if (n.startsWith("DEEPSLATE_") && n.endsWith("_ORE")) {
            double v = ofName(n.substring("DEEPSLATE_".length()));
            return v > 0 ? v + 1 : DEFAULT;
        }

        // --- Holz
        if (n.endsWith("_PLANKS")) return 1;
        if (n.endsWith("_LOG") || n.endsWith("_STEM") || n.endsWith("_WOOD") || n.endsWith("_HYPHAE")) {
            boolean rare = n.contains("MANGROVE") || n.contains("CHERRY") || n.contains("PALE_OAK");
            return rare ? 5 : 4;
        }
        if (n.endsWith("_LEAVES")) return 1;
        if (n.endsWith("_SAPLING")) return 3;
        if (n.equals("MANGROVE_PROPAGULE")) return 4;
        if (n.endsWith("_HANGING_SIGN")) return 5;
        if (n.endsWith("_SIGN")) return 2.5;
        if (n.endsWith("_CHEST_BOAT") || n.endsWith("_CHEST_RAFT")) return 13;
        if (n.endsWith("_BOAT") || n.endsWith("_RAFT")) return 5;
        if (n.endsWith("_FENCE_GATE")) return 4;
        if (n.endsWith("_FENCE")) return 1.7;
        if (n.endsWith("_TRAPDOOR")) return 3;
        if (n.endsWith("_DOOR")) return 2;
        if (n.endsWith("_BUTTON")) return 1;
        if (n.endsWith("_PRESSURE_PLATE")) return 2;

        // --- Stufen, Treppen, Mauern aus dem Wert des Basis-Blocks
        if (n.endsWith("_SLAB")) return derived(n, "_SLAB", 0.5);
        if (n.endsWith("_STAIRS")) return derived(n, "_STAIRS", 1.3);
        if (n.endsWith("_WALL")) return derived(n, "_WALL", 1.0);

        // --- Korallen
        if (n.contains("CORAL")) {
            if (n.startsWith("DEAD_")) return 1;
            if (n.endsWith("_CORAL_BLOCK")) return 8;
            if (n.endsWith("_CORAL_FAN") || n.endsWith("_CORAL")) return 6;
        }

        // --- Faerbbare Items
        String color = colorOf(n);
        if (color != null) {
            String rest = n.substring(color.length() + 1);
            boolean white = color.equals("WHITE");
            switch (rest) {
                case "WOOL": return white ? 6 : 8;
                case "CARPET": return white ? 3 : 4;
                case "BED": return white ? 21 : 25;
                case "BANNER": return 36;
                case "STAINED_GLASS": return 5;
                case "STAINED_GLASS_PANE": return 2;
                case "TERRACOTTA": return 6;
                case "GLAZED_TERRACOTTA": return 8;
                case "CONCRETE":
                case "CONCRETE_POWDER": return 4;
                case "SHULKER_BOX": return 420;
                case "CANDLE": return 10;
                case "DYE": return 3;
                case "BUNDLE": return 22;
                case "HARNESS": return 45;
                default: break;
            }
        }

        // --- Sammel-Items
        if (n.endsWith("_BANNER_PATTERN")) return 40;
        if (n.endsWith("_POTTERY_SHERD")) return 60;
        if (n.endsWith("_BUCKET")) return 20;
        if (n.startsWith("MUSIC_DISC_")) return 150;
        if (n.endsWith("_SMITHING_TEMPLATE")) {
            for (String rare : RARE_TRIMS) if (n.startsWith(rare + "_")) return 500;
            return 150;
        }
        if (n.endsWith("_HEAD") || n.endsWith("_SKULL")) return 120;

        // --- Veredelte Bloecke (poliert, glatt, gemeisselt, rissig, bemoost, geschnitten, entrindet)
        for (String pre : new String[]{"POLISHED_", "SMOOTH_", "CHISELED_", "CRACKED_", "MOSSY_", "CUT_", "STRIPPED_"}) {
            if (n.startsWith(pre)) {
                String base = n.substring(pre.length());
                for (String cand : new String[]{base, base + "_BLOCK", base + "S"}) {
                    double v = ofName(cand);
                    if (v > 0) return v * 1.3;
                }
                return DEFAULT;
            }
        }

        return -1;   // keine Regel -> DEFAULT
    }
}
