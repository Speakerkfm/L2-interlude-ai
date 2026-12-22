package com.livingworlds.botai.director;

/** Wi 4.2/4.3 (§9.2): unified hunts (raid bosses + epics). M5: member
 * objectIds snapshotted at assign — the engine reshuffles organic parties
 * wholesale, and the hunt migrates to whichever live party kept the core.
 * R2 2026-12-22: moved kernel -> director to live next to its ledger. */
public record Hunt(int bossId, String anchorKey, String name, int level, int x, int y, int z, boolean epic, java.util.Set<Long> members, long assignedAt)
{
}
