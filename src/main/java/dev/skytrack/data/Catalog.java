package dev.skytrack.data;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The Items page's view of {@link ItemDatabase}: one {@link Entry} per card.
 * Museum armor-set pieces are folded into one set entry, and museum "parent" links
 * are followed into upgrade chains so a base item sorts right before its upgrades.
 * Rebuilt automatically when the item data changes.
 */
public final class Catalog {
    /** Piece words removed from a piece's name to get its set's name. */
    private static final Pattern PIECE_WORDS = Pattern.compile(
            "\\b(Helmet|Chestplate|Leggings|Boots|Hat|Hood|Cap|Crown|Mask|Head|Tunic|Robe|Vest|Jacket|Shirt|Pants|Trousers|"
                    + "Sandals|Slippers|Shoes|Galoshes|Belt|Cloak|Necklace|Gloves|Gauntlet|Bracelet)\\b");
    private static final List<String> PIECE_ORDER = List.of(
            "HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS", "NECKLACE", "CLOAK", "BELT", "GLOVES", "BRACELET");

    /**
     * One card. A single item has one piece; an armor set has several.
     *
     * @param chainKey   key of the last (best) entry in this entry's upgrade chain
     * @param chainDepth steps from this entry to the end of its chain (base items have the largest depth)
     * @param chainOrder sort key of the chain, taken from its base entry's name
     */
    public record Entry(String key, String name, boolean isSet, List<SkyblockItem> pieces, String tier, String type,
                        String group, List<String> tags, List<String> slayers, String gameStage, double sellPrice,
                        String chainKey, int chainDepth, String chainOrder) {
        public SkyblockItem icon() { return pieces.get(0); }
        public int tierColor() { return SkyblockItem.tierColor(tier); }
        public int tierRank() { return Math.max(0, SkyblockItem.TIERS.indexOf(tier)); }

        public boolean matchesText(String q) {
            if (q.isEmpty()) return true;
            if (name.toLowerCase(Locale.ROOT).contains(q)) return true;
            for (SkyblockItem p : pieces) {
                if (p.name().toLowerCase(Locale.ROOT).contains(q) || p.id().toLowerCase(Locale.ROOT).contains(q)) return true;
            }
            return false;
        }
    }

    // One cached list per museum-only choice (the Items page uses museum-only, slayer pages use everything).
    private static final List<Entry>[] ENTRIES = new List[]{List.of(), List.of()};
    private static final int[] BUILT_FROM = {-1, -1};

    private Catalog() {}

    /** All entries, rebuilt when the item data changes. */
    public static synchronized List<Entry> all(boolean museumOnly) {
        int i = museumOnly ? 1 : 0;
        int size = ItemDatabase.all().size();
        if (size != BUILT_FROM[i]) {
            ENTRIES[i] = build(museumOnly);
            BUILT_FROM[i] = size;
        }
        return ENTRIES[i];
    }

    /**
     * Filters and sorts entries. With {@code chainOrder} the list is grouped by upgrade chain
     * (base first); otherwise it is plain alphabetical.
     */
    public static List<Entry> query(boolean museumOnly, String text, Predicate<Entry> filter, boolean chainOrder) {
        String q = text.toLowerCase(Locale.ROOT).trim();
        Comparator<Entry> order = chainOrder
                ? Comparator.comparing(Entry::chainOrder)
                        .thenComparing(Entry::chainKey)
                        .thenComparing(Comparator.comparingInt(Entry::chainDepth).reversed())
                        .thenComparing(e -> SkyblockItem.sortKey(e.name()))
                : Comparator.comparing(e -> SkyblockItem.sortKey(e.name()));
        return all(museumOnly).stream().filter(filter).filter(e -> e.matchesText(q)).sorted(order).toList();
    }

    /** A single-item entry, for showing any item (e.g. on skill pages) with the same card. */
    public static Entry single(SkyblockItem item) {
        return new Entry(item.id(), item.name(), false, List.of(item), item.tierOrCommon(), typeOf(item),
                ItemFilter.groupOf(item.category()), item.tags(), item.slayerBosses(),
                item.museum() == null ? null : item.museum().gameStage(), item.npcSellPrice(), item.id(), 0, item.sortKey());
    }

    /** The full upgrade chain containing {@code e}, base first (empty if it isn't part of one). */
    public static List<Entry> chainOf(Entry e, boolean museumOnly) {
        List<Entry> chain = all(museumOnly).stream()
                .filter(x -> x.chainKey().equals(e.chainKey()))
                .sorted(Comparator.comparingInt(Entry::chainDepth).reversed().thenComparing(x -> SkyblockItem.sortKey(x.name())))
                .toList();
        return chain.size() > 1 ? chain : List.of();
    }

    private static List<Entry> build(boolean museumOnly) {
        // 1. Group items into units: armor sets by set key, everything else on its own.
        Map<String, List<SkyblockItem>> units = new LinkedHashMap<>();
        Map<String, String> parentOf = new HashMap<>();
        for (SkyblockItem item : ItemDatabase.all()) {
            SkyblockItem.Museum m = item.museum();
            if (museumOnly && m == null) continue;
            String unit = m != null && m.armorSet() != null ? "set:" + m.armorSet() : item.id();
            units.computeIfAbsent(unit, k -> new ArrayList<>()).add(item);
            if (m != null && m.parentFrom() != null && m.parentTo() != null) {
                boolean setLink = m.armorSet() != null && m.parentFrom().equals(m.armorSet());
                parentOf.put(unit, setLink ? "set:" + m.parentTo() : m.parentTo());
            }
        }

        // 2. Make the entries (chain info filled in below).
        Map<String, Entry> byKey = new LinkedHashMap<>();
        for (var e : units.entrySet()) {
            List<SkyblockItem> pieces = new ArrayList<>(e.getValue());
            boolean isSet = e.getKey().startsWith("set:") && pieces.size() > 1;
            pieces.sort(Comparator.comparingInt(Catalog::pieceRank).thenComparing(SkyblockItem::sortKey));
            byKey.put(e.getKey(), makeEntry(e.getKey(), pieces, isSet));
        }

        // 3. Follow upgrade links to find each entry's chain end and depth.
        Map<String, String> chainEnd = new HashMap<>();
        Map<String, Integer> depth = new HashMap<>();
        for (String key : byKey.keySet()) {
            String cur = key;
            int steps = 0;
            Set<String> seen = new HashSet<>();
            while (parentOf.containsKey(cur) && byKey.containsKey(parentOf.get(cur)) && seen.add(cur)) {
                cur = parentOf.get(cur);
                steps++;
            }
            chainEnd.put(key, cur);
            depth.put(key, steps);
        }

        // 4. Each chain sorts under its base entry's name (the deepest entry).
        Map<String, String> chainOrder = new HashMap<>();
        Map<String, Integer> chainBaseDepth = new HashMap<>();
        for (String key : byKey.keySet()) {
            String end = chainEnd.get(key);
            int d = depth.get(key);
            if (d >= chainBaseDepth.getOrDefault(end, -1)) {
                chainBaseDepth.put(end, d);
                chainOrder.put(end, SkyblockItem.sortKey(byKey.get(key).name()));
            }
        }

        List<Entry> out = new ArrayList<>(byKey.size());
        for (var e : byKey.entrySet()) {
            Entry x = e.getValue();
            String end = chainEnd.get(e.getKey());
            out.add(new Entry(x.key(), x.name(), x.isSet(), x.pieces(), x.tier(), x.type(), x.group(), x.tags(), x.slayers(),
                    x.gameStage(), x.sellPrice(), end, depth.get(e.getKey()), chainOrder.get(end)));
        }
        return List.copyOf(out);
    }

    private static Entry makeEntry(String key, List<SkyblockItem> pieces, boolean isSet) {
        SkyblockItem first = pieces.get(0);
        if (!isSet) return single(first);

        String tier = "COMMON";
        int rank = -1;
        double sell = 0;
        Set<String> tags = new TreeSet<>(Comparator.comparingInt(Tags.ORDER::indexOf));
        Set<String> slayers = new LinkedHashSet<>();
        for (SkyblockItem p : pieces) {
            if (p.tierRank() > rank) { rank = p.tierRank(); tier = p.tierOrCommon(); }
            sell += p.npcSellPrice();
            tags.addAll(p.tags());
            slayers.addAll(p.slayerBosses());
        }
        String stage = first.museum() == null ? null : first.museum().gameStage();
        return new Entry(key, setName(key, pieces), true, List.copyOf(pieces), tier, "Armor Set", "Armor",
                List.copyOf(tags), List.copyOf(slayers), stage, sell, key, 0, "");
    }

    /** "Arachne Helmet" + "Arachne Boots" -> "Arachne"; "Perfect Helmet - Tier XII" -> "Perfect - Tier XII". */
    private static String setName(String key, List<SkyblockItem> pieces) {
        String candidate = null;
        for (SkyblockItem p : pieces) {
            String n = PIECE_WORDS.matcher(p.name()).replaceAll("").replaceAll("\\s{2,}", " ").trim();
            if (candidate == null) candidate = n;
            else if (!candidate.equals(n)) { candidate = null; break; }
        }
        if (candidate != null && !candidate.isEmpty()) return candidate;

        // Pieces disagree: fall back to the words all piece names start with, then the set key.
        String[] common = pieces.get(0).name().split(" ");
        int len = common.length;
        for (SkyblockItem p : pieces) {
            String[] w = p.name().split(" ");
            int i = 0;
            while (i < Math.min(len, w.length) && w[i].equals(common[i])) i++;
            len = i;
        }
        if (len > 0) return String.join(" ", Arrays.copyOf(common, len));
        return pretty(key.substring(4));
    }

    private static int pieceRank(SkyblockItem item) {
        int i = item.category() == null ? -1 : PIECE_ORDER.indexOf(item.category());
        return i < 0 ? PIECE_ORDER.size() : i;
    }

    /** Type label for filtering, e.g. "Sword", "Farming Tool", "Other". */
    public static String typeOf(SkyblockItem item) {
        String c = item.category();
        return c == null || c.isEmpty() || c.equals("NONE") ? "Other" : pretty(c);
    }

    /** "FISHING_ROD" -> "Fishing Rod". */
    public static String pretty(String constant) {
        if (constant == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String word : constant.toLowerCase(Locale.ROOT).split("_")) {
            if (word.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return sb.toString();
    }
}
