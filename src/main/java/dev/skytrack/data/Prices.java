package dev.skytrack.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Item prices for display: the lowest AH BIN, and what it costs to craft from its recipe.
 * <p>
 * An ingredient's unit price is its bazaar instant-buy price, else its lowest BIN, else (up to two
 * levels deep) the cost of crafting it. Recipes come from the NEU repo files ({@link ItemLore}).
 * Results are cached until bazaar, AH or recipe data changes.
 */
public final class Prices {
    public enum Source { BAZAAR, AUCTION, CRAFT, NONE }

    public record Unit(double price, Source source) {
        public boolean known() { return source != Source.NONE; }
    }

    public record Line(String id, int qty, Unit unit) {
        public double total() { return unit.known() ? unit.price() * qty : 0; }
    }

    /**
     * @param total    sum of the priced ingredients
     * @param complete every ingredient has a price
     * @param loading  the recipe (or an ingredient's recipe) is still being downloaded
     */
    public record Craft(double total, List<Line> lines, boolean complete, boolean loading) {}

    private static final int DEPTH = 2;
    private static final Map<String, Craft> CACHE = new HashMap<>();
    private static final Craft LOADING = new Craft(0, List.of(), false, true);
    private static long cacheKey = -1;

    private Prices() {}

    /** Starts loading bazaar and AH prices if they're missing or old. */
    public static void ensureFresh() {
        Bazaar.ensureFresh();
        AuctionPrices.ensureFresh();
    }

    /** Changes whenever any price or recipe source changes. */
    public static long version() {
        return ((long) Bazaar.version() << 40) ^ ((long) AuctionPrices.version() << 20) ^ ItemLore.version();
    }

    /** Lowest BIN per unit, or NaN if none is listed. */
    public static double ah(String id) {
        AuctionPrices.Bin b = AuctionPrices.get(id);
        return b == null ? Double.NaN : b.lowest();
    }

    /** Lowest BIN without a recombobulator, or NaN. */
    public static double ahClean(String id) {
        AuctionPrices.Bin b = AuctionPrices.get(id);
        return b == null || b.lowestClean() >= Double.MAX_VALUE / 2 ? Double.NaN : b.lowestClean();
    }

    /** The craft cost of {@code id}, a LOADING placeholder while its recipe downloads, or null if it has no recipe. */
    public static synchronized Craft craft(String id) {
        return craft(id, DEPTH);
    }

    private static Craft craft(String id, int depth) {
        // Only new prices invalidate results. A newly downloaded recipe can't change a result that was
        // already complete, and results still waiting on recipes are never cached (see below).
        long key = ((long) Bazaar.version() << 32) ^ AuctionPrices.version();
        if (key != cacheKey) {
            CACHE.clear();
            cacheKey = key;
        }
        String cacheId = id + "#" + depth;
        if (CACHE.containsKey(cacheId)) return CACHE.get(cacheId);

        ItemLore.Lore lore = ItemLore.get(id);
        Craft result;
        if (lore.state() == ItemLore.State.LOADING) {
            result = LOADING;
        } else if (lore.recipe().isEmpty()) {
            result = null;
        } else {
            List<Line> lines = new ArrayList<>();
            double total = 0;
            boolean complete = true, loading = false;
            for (var e : lore.recipe().entrySet()) {
                Unit u = unit(e.getKey(), depth - 1);
                if (u == null) { loading = true; u = new Unit(0, Source.NONE); }
                if (!u.known()) complete = false;
                Line line = new Line(e.getKey(), e.getValue(), u);
                lines.add(line);
                total += line.total();
            }
            lines.sort((a, b) -> Double.compare(b.total(), a.total()));
            result = new Craft(total, List.copyOf(lines), complete, loading);
        }
        // Don't cache anything still waiting on a recipe download: the next call should look again.
        if (result == null || !result.loading()) CACHE.put(cacheId, result);
        return result;
    }

    /** Price of one unit of an ingredient; null while its recipe is still loading. */
    private static Unit unit(String id, int depth) {
        Bazaar.Price bz = Bazaar.get(id);
        if (bz != null && bz.buy() > 0) return new Unit(bz.buy(), Source.BAZAAR);
        double ah = ah(id);
        if (!Double.isNaN(ah)) return new Unit(ah, Source.AUCTION);
        if (depth > 0) {
            Craft c = craft(id, depth);
            if (c == LOADING) return null;
            if (c != null && c.complete()) return new Unit(c.total(), Source.CRAFT);
        }
        return new Unit(0, Source.NONE);
    }
}
