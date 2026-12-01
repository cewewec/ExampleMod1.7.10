package com.myname.mymodid;

import java.io.File;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.config.Configuration;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLLoadCompleteEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

/**
 * Gives (nearly) every GTNH item a ProjectE EMC value by solving a value graph over all
 * GregTech-style machine recipes, anchored on ores/vanilla items, with an energy surcharge
 * that grows with voltage tier so high-tier items cost far more than their raw materials.
 */
@Mod(
    modid = EMCBalance.MODID,
    name = "EMC Balance",
    version = "1.0.0",
    dependencies = "required-after:ProjectE;after:gregtech;after:bartworks;after:miscutils;after:GoodGenerator")
public class EMCBalance {

    public static final String MODID = "emcbalance";
    public static final Logger LOG = LogManager.getLogger(MODID);

    private File cfgRoot;
    private File dir;
    private Configuration cfg;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent e) {
        cfgRoot = e.getModConfigurationDirectory();
        dir = new File(cfgRoot, MODID);
        dir.mkdirs();
        cfg = new Configuration(new File(cfgRoot, MODID + ".cfg"));
    }

    // LoadComplete: every mod (GT, BartWorks, GT++) has finished registering recipes by now,
    // and ProjectE builds its own EMC map later (server start), so our custom values get used as anchors.
    @Mod.EventHandler
    public void loadComplete(FMLLoadCompleteEvent e) {
        try {
            run();
        } catch (Throwable t) {
            LOG.error("EMC generation failed", t);
        }
    }

    private void run() throws Exception {
        double emcPerEU = cfg.getFloat(
            "emcPerEU",
            "balance",
            0.02f,
            0f,
            100f,
            "EMC added per EU spent in a recipe. Raise to make machine-heavy items pricier.");
        double tierSurcharge = cfg.getFloat(
            "tierSurcharge",
            "balance",
            0.12f,
            0f,
            5f,
            "Extra energy cost multiplier per voltage tier (cost *= 1 + this * tier).");
        double rawFluid = cfg.getFloat(
            "rawFluidEmcPerMb",
            "balance",
            0.1f,
            0f,
            100f,
            "EMC per mB for fluids nothing produces (oil, salt water, ...). 1000 mB ~ one item.");
        double oreMult = cfg.getFloat(
            "oreSeedMultiplier",
            "balance",
            2.0f,
            0.1f,
            20f,
            "Initial ore value as a multiple of its ingot/gem value. Gets auto-raised if processing yields more.");
        int maxEmc = cfg.getInt("maxEmc", "balance", 1_000_000_000, 1, Integer.MAX_VALUE, "Hard cap per item.");
        boolean dryRun = cfg.getBoolean("dryRun", "general", false, "Write reports only; do not register EMC.");
        if (cfg.hasChanged()) cfg.save();

        Graph g = new Graph();
        int[] stats = GTRecipes.load(g, emcPerEU, tierSurcharge);
        LOG.info("Read {} recipes ({} failed)", stats[0], stats[1]);

        Seeds seeds = Seeds.build(dir, g, oreMult, rawFluid);
        Map<String, Double> val = g.balance(seeds, LOG);
        for (Map.Entry<String, Double> f : seeds.forced.entrySet()) {
            val.put(f.getKey(), f.getValue());
            String k = f.getKey();
            if (k.startsWith("i:") && !g.stacks.containsKey(k)) {
                int c = k.lastIndexOf(':');
                Item it = (Item) Item.itemRegistry.getObject(k.substring(2, c));
                if (it != null) {
                    try {
                        g.stacks.put(k, new ItemStack(it, 1, Integer.parseInt(k.substring(c + 1))));
                    } catch (NumberFormatException ignored) {}
                }
            }
        }

        int registered = 0;
        TreeMap<String, Double> report = new TreeMap<>();
        for (Map.Entry<String, Double> en : val.entrySet()) {
            String key = en.getKey();
            if (!key.startsWith("i:")) continue;
            report.put(key, en.getValue());
            ItemStack st = g.stacks.get(key);
            if (st == null) continue;
            boolean vanilla = key.startsWith("i:minecraft:") && !seeds.forced.containsKey(key);
            if (vanilla) continue; // ProjectE already owns vanilla values
            int emc = (int) Math.min((long) maxEmc, Math.max(1L, Math.round(en.getValue())));
            if (!dryRun && !registerEmc(st.copy(), emc)) continue;
            registered++;
        }
        LOG.info("Registered {} EMC values{}", registered, dryRun ? " (dry run)" : "");

        writeReports(report);
    }

    // ---- ProjectE access by reflection (no compile-time dependency on the ProjectE jar) ----
    private Object emcProxy;
    private java.lang.reflect.Method regMethod;
    private boolean regLongArg;
    private boolean proxyFailed;

    private boolean registerEmc(ItemStack stack, int emc) {
        if (proxyFailed) return false;
        try {
            if (regMethod == null) {
                Class<?> api = Class.forName("moze_intel.projecte.api.ProjectEAPI");
                java.lang.reflect.Method getter = api.getMethod("getEMCProxy");
                emcProxy = getter.invoke(null);
                for (java.lang.reflect.Method m : getter.getReturnType()
                    .getMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (!m.getName()
                        .equals("registerCustomEMC") || p.length != 2) continue;
                    if (!p[0].isAssignableFrom(ItemStack.class)) continue;
                    if (p[1] != int.class && p[1] != long.class && p[1] != Integer.class && p[1] != Long.class)
                        continue;
                    // prefer the ItemStack overload over the Object one
                    if (regMethod == null || p[0] == ItemStack.class) {
                        regMethod = m;
                        regLongArg = p[1] == long.class || p[1] == Long.class;
                    }
                }
                if (regMethod == null)
                    throw new NoSuchMethodException("IEMCProxy.registerCustomEMC(ItemStack, int|long)");
            }
            regMethod.invoke(emcProxy, stack, regLongArg ? (Object) Long.valueOf(emc) : (Object) Integer.valueOf(emc));
            return true;
        } catch (Throwable t) {
            proxyFailed = true;
            LOG.error("Could not register EMC with ProjectE; values will only be written to reports", t);
            return false;
        }
    }

    private void writeReports(TreeMap<String, Double> report) throws Exception {
        try (PrintWriter w = new PrintWriter(new File(dir, "values.txt"), "UTF-8")) {
            for (Map.Entry<String, Double> e : report.entrySet()) w.println(
                e.getKey()
                    .substring(2) + "="
                    + Math.round(e.getValue()));
        }
        TreeSet<String> missing = new TreeSet<>();
        for (Object o : Item.itemRegistry) {
            Item item = (Item) o;
            List<ItemStack> subs = new ArrayList<>();
            try {
                CreativeTabs tab = item.getCreativeTab();
                item.getSubItems(item, tab, subs);
            } catch (Throwable ignored) {}
            if (subs.isEmpty()) subs.add(new ItemStack(item, 1, 0));
            for (ItemStack s : subs) {
                if (s == null || s.getItem() == null) continue;
                String k = Graph.keyOf(s);
                if (!report.containsKey(k) && !k.startsWith("i:minecraft:")) missing.add(k.substring(2));
            }
        }
        try (PrintWriter w = new PrintWriter(new File(dir, "unvalued.txt"), "UTF-8")) {
            w.println("# Items with no derivable EMC. Add 'modid:name:meta=value' to seeds.txt and restart.");
            for (String m : missing) w.println(m);
        }
        LOG.info("{} items still unvalued; see {}", missing.size(), new File(dir, "unvalued.txt"));
    }
}
