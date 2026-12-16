package com.livingworlds.botai.mind;

/**
 * One zone anchor (§9.8) as plain data (Wi 2.6): the picker stays game-free,
 * the adapter loads these from data/botai/zone-anchors.json.
 */
public record Anchor(String name, int minLevel, int maxLevel, double weight, int x, int y, int z)
{
}
