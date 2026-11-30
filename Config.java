package com.myname.mymodid;

import java.io.File;

import net.minecraftforge.common.config.Configuration;

public class Config {

    private static final String[] DEFAULT_INCLUDE = { "BasicMachine", "MultiBlockBase", "TileEntityFurnace" };

    /** How many times each machine updates per game tick. 1 = vanilla. */
    public static int multiplier = 4;
    /** A tile entity (or GT meta tile entity) is boosted if any class name in its hierarchy contains one of these. */
    public static String[] include = DEFAULT_INCLUDE;
    /** Anything whose class hierarchy contains one of these is never boosted. */
    public static String[] exclude = new String[0];
    /** Max milliseconds per world tick spent on extra updates (0 = unlimited). Protects against lag spikes. */
    public static int budgetMs = 30;

    public static void synchronizeConfiguration(File configFile) {
        Configuration cfg = new Configuration(configFile);

        multiplier = cfg.getInt(
            "multiplier",
            "general",
            4,
            1,
            1000,
            "Updates per tick for every boosted machine. 1 = vanilla speed. Energy use scales with this too.");
        include = cfg.getStringList(
            "include",
            "general",
            DEFAULT_INCLUDE,
            "Class-name fragments to boost. Matched against the tile entity AND (for GregTech) its meta tile entity, including superclasses.");
        exclude = cfg.getStringList(
            "exclude",
            "general",
            new String[0],
            "Class-name fragments that are never boosted (checked after include).");
        budgetMs = cfg.getInt(
            "budgetMs",
            "general",
            30,
            0,
            50,
            "Max milliseconds per world tick spent on extra updates. 0 = unlimited.");

        if (cfg.hasChanged()) {
            cfg.save();
        }
    }
}
