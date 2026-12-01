package com.myname.mymodid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import org.apache.logging.log4j.Logger;

/**
 * Nodes are strings: "i:modid:name:meta" for items, "f:fluidname" for fluids (value is per mB).
 * 1000 mB of fluid is treated as roughly one item when a recipe's cost is split across its outputs.
 */
final class Graph {

    static final double FLUID_UNIT = 0.001;

    static final class R {

        String[] in, out;
        double[] inN, outN;
        double energy;
    }

    final List<R> recipes = new ArrayList<>();
    final Map<String, ItemStack> stacks = new HashMap<>();
    final Set<String> produced = new HashSet<>();
    final Set<String> consumed = new HashSet<>();

    static String keyOf(ItemStack s) {
        return "i:" + Item.itemRegistry.getNameForObject(s.getItem()) + ":" + s.getItemDamage();
    }

    String reg(ItemStack s) {
        String k = keyOf(s);
        if (!stacks.containsKey(k)) {
            ItemStack c = s.copy();
            c.stackSize = 1;
            c.setTagCompound(null);
            stacks.put(k, c);
        }
        return k;
    }

    static double unit(String key) {
        return key.startsWith("f:") ? FLUID_UNIT : 1.0;
    }

    void add(Map<String, Double> in, Map<String, Double> out, double energy) {
        // net out catalysts / returned containers
        for (String k : new ArrayList<>(in.keySet())) {
            Double o = out.get(k);
            if (o == null) continue;
            double d = in.get(k) - o;
            if (d > 0) {
                in.put(k, d);
                out.remove(k);
            } else if (d < 0) {
                out.put(k, -d);
                in.remove(k);
            } else {
                in.remove(k);
                out.remove(k);
            }
        }
        if (out.isEmpty() || in.isEmpty()) return;
        R r = new R();
        r.in = in.keySet()
            .toArray(new String[0]);
        r.inN = in.values()
            .stream()
            .mapToDouble(Double::doubleValue)
            .toArray();
        r.out = out.keySet()
            .toArray(new String[0]);
        r.outN = out.values()
            .stream()
            .mapToDouble(Double::doubleValue)
            .toArray();
        r.energy = energy;
        recipes.add(r);
        for (String s : r.out) produced.add(s);
        for (String s : r.in) consumed.add(s);
    }

    /** Cheapest-derivation fixpoint. Seeded nodes are never overwritten. */
    Map<String, Double> solve(Map<String, Double> seeds) {
        Map<String, Double> val = new HashMap<>(seeds);
        for (int iter = 0; iter < 300; iter++) {
            boolean changed = false;
            for (R r : recipes) {
                double cost = r.energy;
                boolean ok = true;
                for (int i = 0; i < r.in.length; i++) {
                    Double v = val.get(r.in[i]);
                    if (v == null) {
                        ok = false;
                        break;
                    }
                    cost += v * r.inN[i];
                }
                if (!ok) continue;
                double units = 0;
                for (int i = 0; i < r.out.length; i++) units += r.outN[i] * unit(r.out[i]);
                if (units <= 0) continue;
                double perUnit = cost / units;
                for (String o : r.out) {
                    if (seeds.containsKey(o)) continue;
                    double v = perUnit * unit(o);
                    Double cur = val.get(o);
                    if (cur == null || v < cur * (1 - 1e-9)) {
                        val.put(o, v);
                        changed = true;
                    }
                }
            }
            if (!changed) break;
        }
        return val;
    }

    /**
     * Anti-arbitrage: a machine recipe must never output more EMC than it consumed (+ the energy credit).
     * Derived values satisfy this by construction; seeded outputs (ingots, vanilla items) can violate it,
     * in which case we raise the raw (unproduced, unlocked) inputs such as ores until it holds.
     */
    Map<String, Double> balance(Seeds s, Logger log) {
        Map<String, Double> seeds = new HashMap<>(s.value);
        Set<String> liftable = new HashSet<>();
        for (String k : seeds.keySet())
            if (!s.locked.contains(k) && !produced.contains(k) && seeds.get(k) > 0) liftable.add(k);

        Map<String, Double> val = null;
        for (int round = 0; round < 40; round++) {
            val = solve(seeds);
            if (!lift(val, seeds, liftable, log)) break;
        }
        int bad = 0;
        for (R r : recipes) if (violates(r, val)) bad++;
        log.info("{} recipes still out-value their inputs (locked/vanilla inputs); see debug", bad);
        return val;
    }

    private boolean violates(R r, Map<String, Double> val) {
        double[] t = totals(r, val, null);
        return t != null && t[1] > t[0] * 1.0001;
    }

    /** returns {inItemsValue + energy, outValue, liftableInValue} or null if some node is unvalued. */
    private double[] totals(R r, Map<String, Double> val, Set<String> liftable) {
        double in = r.energy, out = 0, lift = 0;
        for (int i = 0; i < r.in.length; i++) {
            Double v = val.get(r.in[i]);
            if (v == null) return null;
            in += v * r.inN[i];
            if (liftable != null && liftable.contains(r.in[i])) lift += v * r.inN[i];
        }
        for (int i = 0; i < r.out.length; i++) {
            Double v = val.get(r.out[i]);
            if (v == null) return null;
            out += v * r.outN[i];
        }
        return new double[] { in, out, lift };
    }

    private boolean lift(Map<String, Double> val, Map<String, Double> seeds, Set<String> liftable, Logger log) {
        boolean any = false;
        Set<String> done = new HashSet<>(); // lift each raw seed at most once per round; re-solve then re-check
        for (R r : recipes) {
            double[] t = totals(r, val, liftable);
            if (t == null || t[1] <= t[0] * 1.0001 || t[2] <= 0) continue;
            double fixedIn = t[0] - r.energy - t[2];
            double needed = t[1] - r.energy - fixedIn;
            double f = needed / t[2];
            if (f <= 1.0001) continue;
            for (String k : r.in) {
                if (!liftable.contains(k) || !done.add(k)) continue;
                seeds.put(k, seeds.get(k) * f);
                any = true;
            }
        }
        return any;
    }
}
