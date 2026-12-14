package dev.skytrack.data;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Accessory families and magical power.
 * <p>
 * A family is a line of accessories where only the best one counts in the accessory bag
 * (Wolf Talisman → Wolf Ring → Wolf Artifact). Families come from two sources, joined:
 * the NEU repo's {@code talisman_upgrades}, and names that differ only in the last word
 * (X Talisman → X Ring → X Artifact → X Relic), which fills gaps in the NEU list such as Haste Talisman.
 * Upgrades are followed all the way up, so owning a Relic covers the Artifact, Ring and Talisman below it.
 * Admin / unobtainable accessories are left out.
 */
public final class Accessories {
    private static final List<String> SUFFIXES = List.of("talisman", "ring", "artifact", "relic");
    private static final String RECOMBOBULATOR = "RECOMBOBULATOR_3000";

    /**
     * One way to gain magical power.
     *
     * @param item   the accessory to buy, or the owned one to recombobulate
     * @param recomb true for "recombobulate this", false for "buy / craft this"
     * @param gain   magical power gained
     * @param cost   coins
     * @param via    "AH", "Craft" or "Bazaar"
     */
    public record Option(SkyblockItem item, boolean recomb, int gain, double cost, String via) {
        public double perMp() { return cost / gain; }
    }

    private static Map<String, Set<String>> better = Map.of();
    private static Map<String, String> familyOf = Map.of();               // accessory id -> family root id
    private static Map<String, List<SkyblockItem>> families = Map.of();   // root -> members, weakest first
    private static String builtKey = "";

    private Accessories() {}

    // ------------------------------------------------------------ families

    private static void rebuild() {
        String key = ItemDatabase.all().size() + "/" + Upgrades.version();
        if (key.equals(builtKey)) return;

        Map<String, SkyblockItem> acc = new LinkedHashMap<>();
        for (SkyblockItem i : ItemDatabase.all()) {
            if ("ACCESSORY".equals(i.category()) && !i.hiddenByDefault()) acc.put(i.id(), i);
        }

        // Directed "is upgraded into" edges.
        Map<String, Set<String>> up = new HashMap<>();
        for (var e : Upgrades.talismanUpgrades().entrySet()) {
            if (!acc.containsKey(e.getKey())) continue;
            for (String u : e.getValue()) if (acc.containsKey(u) && !u.equals(e.getKey())) up.computeIfAbsent(e.getKey(), k -> new HashSet<>()).add(u);
        }
        Map<String, List<SkyblockItem>> stems = new HashMap<>();
        for (SkyblockItem i : acc.values()) {
            String n = i.name().toLowerCase(Locale.ROOT).trim();
            int sp = n.lastIndexOf(' ');
            if (sp > 0 && SUFFIXES.contains(n.substring(sp + 1))) stems.computeIfAbsent(n.substring(0, sp), k -> new ArrayList<>()).add(i);
        }
        for (List<SkyblockItem> line : stems.values()) {
            if (line.size() < 2) continue;
            line.sort(Comparator.comparingInt(Accessories::suffixRank));
            for (int a = 0; a < line.size() - 1; a++) {
                SkyblockItem lo = line.get(a), hi = line.get(a + 1);
                if (suffixRank(lo) < suffixRank(hi)) up.computeIfAbsent(lo.id(), k -> new HashSet<>()).add(hi.id());
            }
        }

        // Everything reachable upwards = everything that covers this accessory.
        Map<String, Set<String>> reach = new HashMap<>();
        for (String id : acc.keySet()) {
            Set<String> seen = new HashSet<>();
            ArrayDeque<String> todo = new ArrayDeque<>(up.getOrDefault(id, Set.of()));
            while (!todo.isEmpty()) {
                String n = todo.pop();
                if (!n.equals(id) && seen.add(n)) todo.addAll(up.getOrDefault(n, Set.of()));
            }
            reach.put(id, Set.copyOf(seen));
        }

        // Families = connected groups (union-find over the edges).
        Map<String, String> parent = new HashMap<>();
        for (String id : acc.keySet()) parent.put(id, id);
        for (var e : up.entrySet()) for (String u : e.getValue()) union(parent, e.getKey(), u);
        Map<String, String> fam = new HashMap<>();
        Map<String, List<SkyblockItem>> fams = new LinkedHashMap<>();
        for (SkyblockItem i : acc.values()) {
            String root = find(parent, i.id());
            fam.put(i.id(), root);
            fams.computeIfAbsent(root, k -> new ArrayList<>()).add(i);
        }
        for (List<SkyblockItem> members : fams.values()) {
            // Weakest first: fewer upgrades above it means stronger.
            members.sort(Comparator.comparingInt((SkyblockItem m) -> -reach.get(m.id()).size()).thenComparingInt(m -> mp(m.tierOrCommon())));
        }

        better = reach;
        familyOf = fam;
        families = fams;
        builtKey = key;
    }

    private static int suffixRank(SkyblockItem i) {
        String n = i.name().toLowerCase(Locale.ROOT).trim();
        return SUFFIXES.indexOf(n.substring(n.lastIndexOf(' ') + 1));
    }

    private static String find(Map<String, String> p, String x) {
        while (!p.get(x).equals(x)) { p.put(x, p.get(p.get(x))); x = p.get(x); }
        return x;
    }

    private static void union(Map<String, String> p, String a, String b) {
        String ra = find(p, a), rb = find(p, b);
        if (!ra.equals(rb)) p.put(ra, rb);
    }

    /** Accessories that replace {@code id} in the bag (all tiers above it). */
    public static synchronized Set<String> better(String id) {
        rebuild();
        return better.getOrDefault(id, Set.of());
    }

    /** Number of distinct accessory families: the most accessories that can count at once. */
    public static synchronized int familyCount() {
        rebuild();
        return families.size();
    }

    /** Families with at least one member owned. */
    public static synchronized int ownedFamilies() {
        rebuild();
        if (!PlayerData.hasData()) return 0;
        int n = 0;
        for (List<SkyblockItem> m : families.values()) if (m.stream().anyMatch(i -> PlayerData.owns(i.id()))) n++;
        return n;
    }

    /** True for admin/unobtainable accessories, which don't count. */
    public static synchronized boolean counts(String id) {
        rebuild();
        return familyOf.containsKey(id);
    }

    // ------------------------------------------------------------ magical power

    /** Magical power of one accessory of this rarity. */
    public static int mp(String tier) {
        return switch (tier) {
            case "COMMON", "SPECIAL" -> 3;
            case "UNCOMMON", "VERY_SPECIAL" -> 5;
            case "RARE" -> 8;
            case "EPIC" -> 12;
            case "LEGENDARY" -> 16;
            case "MYTHIC" -> 22;
            default -> 0;
        };
    }

    private static String nextTier(String tier) {
        return switch (tier) {
            case "COMMON" -> "UNCOMMON";
            case "UNCOMMON" -> "RARE";
            case "RARE" -> "EPIC";
            case "EPIC" -> "LEGENDARY";
            case "LEGENDARY" -> "MYTHIC";
            case "SPECIAL" -> "VERY_SPECIAL";
            default -> tier;
        };
    }

    /** MP of an accessory as the player has it (+1 rarity when recombobulated). Hegemony counts double. */
    private static int ownedMp(SkyblockItem i) {
        String tier = i.tierOrCommon();
        if (PlayerData.recombobulated(i.id())) tier = nextTier(tier);
        int mp = mp(tier);
        return "HEGEMONY_ARTIFACT".equals(i.id()) ? mp * 2 : mp;
    }

    /** The owned family member giving the most MP, or null. */
    private static SkyblockItem bestOwned(List<SkyblockItem> members) {
        SkyblockItem best = null;
        for (SkyblockItem m : members) {
            if (PlayerData.owns(m.id()) && (best == null || ownedMp(m) > ownedMp(best))) best = m;
        }
        return best;
    }

    /** Estimated magical power from the synced accessories (one per family). */
    public static synchronized int totalMp() {
        rebuild();
        if (!PlayerData.hasData()) return 0;
        int total = 0;
        for (List<SkyblockItem> m : families.values()) {
            SkyblockItem b = bestOwned(m);
            if (b != null) total += ownedMp(b);
        }
        return total;
    }

    /**
     * The cheapest way to gain MP in each family (buy/craft a better member), plus recombobulating
     * each family's owned best accessory. Options without a known price are left out.
     * Sorted by coins per MP, cheapest first.
     */
    public static synchronized List<Option> cheapestMp() {
        rebuild();
        List<Option> out = new ArrayList<>();
        Bazaar.Price recomb = Bazaar.get(RECOMBOBULATOR);
        for (List<SkyblockItem> members : families.values()) {
            SkyblockItem owned = PlayerData.hasData() ? bestOwned(members) : null;
            int have = owned == null ? 0 : ownedMp(owned);

            Option best = null;
            for (SkyblockItem m : members) {
                if (PlayerData.owns(m.id())) continue;
                int gain = mp(m.tierOrCommon()) * ("HEGEMONY_ARTIFACT".equals(m.id()) ? 2 : 1) - have;
                if (gain <= 0) continue;
                Option o = buyOption(m, gain, members);
                if (o != null && (best == null || o.perMp() < best.perMp())) best = o;
            }
            if (best != null) out.add(best);

            if (owned != null && !PlayerData.recombobulated(owned.id()) && recomb != null && recomb.buy() > 0) {
                int gain = mp(nextTier(owned.tierOrCommon())) - mp(owned.tierOrCommon());
                if (gain > 0) out.add(new Option(owned, true, gain, recomb.buy(), "Bazaar"));
            }
        }
        out.sort(Comparator.comparingDouble(Option::perMp));
        return out;
    }

    /** Buying it on the AH, or crafting it; a lower tier you own that the recipe uses costs nothing. */
    private static Option buyOption(SkyblockItem m, int gain, List<SkyblockItem> family) {
        double ah = Prices.ah(m.id());
        double craft = Double.NaN;
        Prices.Craft c = Prices.craft(m.id());
        if (c != null && !c.loading() && !c.lines().isEmpty()) {
            double sum = 0;
            boolean complete = true;
            for (Prices.Line l : c.lines()) {
                boolean ownedLowerTier = PlayerData.owns(l.id()) && family.stream().anyMatch(f -> f.id().equals(l.id()));
                if (ownedLowerTier) continue;
                if (!l.unit().known()) { complete = false; break; }
                sum += l.total();
            }
            if (complete) craft = sum;
        }
        if (Double.isNaN(ah) && Double.isNaN(craft)) return null;
        if (Double.isNaN(ah) || (!Double.isNaN(craft) && craft < ah)) return new Option(m, false, gain, Math.max(0, craft), "Craft");
        return new Option(m, false, gain, ah, "AH");
    }
}
