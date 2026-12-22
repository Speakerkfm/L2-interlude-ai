package com.livingworlds.botai.director;

/** Wi 4.5 (§12.5): the single live mass battle (officer rally). R2/R5
 * 2026-12-22: moved kernel -> director next to MassPlan; a mutable state
 * carrier for the tick glue in BotAiBootstrap. */
public final class MassState
{
	public final long pairKey;
	public final int clanA;
	public final int clanB;
	public final String rally;
	public final int rx;
	public final int ry;
	public final int rz;
	public final long callMs;
	public boolean active;
	public long startMs;
	public int deathsA;
	public int deathsB;
	public final java.util.Set<Long> assembledA = java.util.concurrent.ConcurrentHashMap.newKeySet();
	public final java.util.Set<Long> assembledB = java.util.concurrent.ConcurrentHashMap.newKeySet();

	public MassState(long pairKey, int clanA, int clanB, String rally, int rx, int ry, int rz, long callMs)
	{
		this.pairKey = pairKey;
		this.clanA = clanA;
		this.clanB = clanB;
		this.rally = rally;
		this.rx = rx;
		this.ry = ry;
		this.rz = rz;
		this.callMs = callMs;
	}
}
