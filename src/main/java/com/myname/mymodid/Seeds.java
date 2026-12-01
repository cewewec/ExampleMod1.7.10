package com.myname.mymodid;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.PrintWriter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;

/**
 * Anchor values. Everything else is derived from recipes.
 * - vanilla items: ProjectE's standard values (locked, never auto-adjusted)
 * - ores of known materials: ingot value * oreSeedMultiplier; ingot/gem/dust of those materials = ingot value
 * - raw fluids nothing produces: flat per-mB value
 * - config/emcbalance/seeds.txt: user overrides (final, win over everything)
 */
final class Seeds {

    final Map<String, Double> value = new HashMap<>();
    final Set<String> locked = new HashSet<>();
    final Map<String, Double> forced = new HashMap<>();

    /** EMC per ingot / gem / dust. Tuned so tiers roughly follow GTNH progression. */
    private static final Map<String, Double> BASE = new HashMap<>();
    static {
        String[][] t = { { "Iron", "256" }, { "Copper", "128" }, { "Tin", "192" }, { "Lead", "256" }, { "Zinc", "192" },
            { "Nickel", "320" }, { "Aluminium", "384" }, { "Silver", "512" }, { "Gold", "2048" }, { "Antimony", "384" },
            { "Bismuth", "384" }, { "Cobalt", "448" }, { "Chrome", "768" }, { "Manganese", "384" },
            { "Titanium", "1536" }, { "Tungsten", "2048" }, { "Platinum", "4096" }, { "Palladium", "4096" },
            { "Iridium", "8192" }, { "Osmium", "8192" }, { "Uranium", "3072" }, { "Thorium", "2048" },
            { "Plutonium", "6144" }, { "Naquadah", "16384" }, { "Neodymium", "3072" }, { "Molybdenum", "1024" },
            { "Vanadium", "1024" }, { "Beryllium", "1536" }, { "Lithium", "512" }, { "Sulfur", "64" }, { "Salt", "32" },
            { "Diamond", "8192" }, { "Emerald", "16384" }, { "Ruby", "4096" }, { "Sapphire", "4096" },
            { "GreenSapphire", "4096" }, { "Topaz", "1024" }, { "Quartz", "256" }, { "CertusQuartz", "256" },
            { "Lapis", "864" }, { "Coal", "128" }, };
        for (String[] e : t) BASE.put(e[0], Double.parseDouble(e[1]));
    }

    private static final String[] STONE_PREFIXES = { "Netherrack", "Endstone", "Black", "Red", "Marble", "Basalt",
        "Granite" };

    static Seeds build(File dir, Graph g, double oreMult, double rawFluid) throws Exception {
        Seeds s = new Seeds();
        s.ores(g, oreMult);
        s.vanilla(g);
        s.fluids(g, rawFluid);
        s.userFile(g, new File(dir, "seeds.txt"));
        return s;
    }

    // ---- vanilla (ProjectE standard values) ----
    private void v(Graph g, String name, int meta, double val) {
        String k = "i:minecraft:" + name + ":" + meta;
        value.put(k, val);
        locked.add(k);
    }

    private void vanilla(Graph g) {
        for (String n : new String[] { "cobblestone", "stone", "dirt", "sand", "gravel", "netherrack", "end_stone",
            "ice", "snowball" }) v(g, n, 0, 1);
        for (int m = 0; m < 4; m++) v(g, "log", m, 32);
        for (int m = 0; m < 2; m++) v(g, "log2", m, 32);
        for (int m = 0; m < 6; m++) v(g, "sapling", m, 32);
        v(g, "coal", 0, 128);
        v(g, "coal", 1, 32);
        v(g, "iron_ingot", 0, 256);
        v(g, "gold_ingot", 0, 2048);
        v(g, "diamond", 0, 8192);
        v(g, "emerald", 0, 16384);
        v(g, "redstone", 0, 64);
        v(g, "dye", 4, 864);
        v(g, "quartz", 0, 256);
        v(g, "glowstone_dust", 0, 384);
        v(g, "clay_ball", 0, 256);
        v(g, "reeds", 0, 32);
        v(g, "flint", 0, 4);
        v(g, "leather", 0, 64);
        v(g, "string", 0, 12);
        v(g, "bone", 0, 144);
        v(g, "slime_ball", 0, 32);
        v(g, "gunpowder", 0, 192);
        v(g, "blaze_rod", 0, 1536);
        v(g, "ender_pearl", 0, 1024);
        v(g, "obsidian", 0, 64);
        v(g, "feather", 0, 48);
        v(g, "nether_wart", 0, 24);
        v(g, "ghast_tear", 0, 4096);
        v(g, "nether_star", 0, 139264);
        v(g, "apple", 0, 128);
        v(g, "wheat", 0, 24);
    }

    // ---- ores / materials ----
    private Double base(String mat) {
        Double b = BASE.get(mat);
        if (b != null) return b;
        try { // fallback: scale by blast furnace temperature of the GT material
            Class<?> c = Class.forName("gregtech.api.enums.Materials");
            Object m = c.getMethod("get", String.class)
                .invoke(null, mat);
            if (m == null) return null;
            int temp = c.getField("mBlastFurnaceTemp")
                .getInt(m);
            return 160.0 + 0.8 * Math.max(0, temp);
        } catch (Throwable t) {
            return null;
        }
    }

    private void ores(Graph g, double oreMult) {
        Set<String> mats = new HashSet<>();
        for (String name : OreDictionary.getOreNames()) {
            if (!name.startsWith("ore") || name.length() <= 3) continue;
            String rest = name.substring(3);
            boolean small = false;
            if (rest.startsWith("Small")) {
                small = true;
                rest = rest.substring(5);
            }
            Double b = base(rest);
            if (b == null) {
                for (String p : STONE_PREFIXES) {
                    if (rest.startsWith(p) && rest.length() > p.length()) {
                        rest = rest.substring(p.length());
                        b = base(rest);
                        break;
                    }
                }
            }
            if (b == null) continue;
            mats.add(rest);
            double v = small ? b : b * oreMult;
            for (ItemStack st : OreDictionary.getOres(name)) {
                if (st == null || st.getItem() == null || st.getItemDamage() == 32767) continue;
                value.put(g.reg(st), v);
            }
        }
        for (String m : mats) {
            double b = base(m);
            for (String prefix : new String[] { "ingot", "gem", "dust" })
                for (ItemStack st : OreDictionary.getOres(prefix + m)) {
                    if (st == null || st.getItem() == null || st.getItemDamage() == 32767) continue;
                    value.put(g.reg(st), b);
                }
        }
    }

    // ---- fluids ----
    private void fluids(Graph g, double rawFluid) {
        value.put("f:water", 0.05);
        locked.add("f:water");
        value.put("f:lava", 0.064);
        locked.add("f:lava");
        value.put("f:air", 0.0);
        locked.add("f:air");
        for (String k : g.consumed)
            if (k.startsWith("f:") && !g.produced.contains(k) && !value.containsKey(k)) value.put(k, rawFluid);
    }

    // ---- user overrides ----
    private void userFile(Graph g, File f) throws Exception {
        if (!f.exists()) {
            try (PrintWriter w = new PrintWriter(f, "UTF-8")) {
                w.println("# Final EMC overrides. One per line:");
                w.println("#   modid:itemname:meta=value      (e.g. minecraft:iron_ingot:0=256)");
                w.println("#   ore:oreDictName=value          (e.g. ore:ingotSteel=640)");
                w.println("#   fluid:name=value               (EMC per mB)");
            }
            return;
        }
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || !line.contains("=")) continue;
                String[] kv = line.split("=", 2);
                double val;
                try {
                    val = Double.parseDouble(kv[1].trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                String key = kv[0].trim();
                if (key.startsWith("ore:")) {
                    for (ItemStack st : OreDictionary.getOres(key.substring(4)))
                        if (st != null && st.getItem() != null && st.getItemDamage() != 32767) force(g.reg(st), val);
                } else if (key.startsWith("fluid:")) {
                    force("f:" + key.substring(6), val);
                } else {
                    force("i:" + key, val);
                }
            }
        }
    }

    private void force(String k, double val) {
        value.put(k, val);
        locked.add(k);
        forced.put(k, val);
    }
}
