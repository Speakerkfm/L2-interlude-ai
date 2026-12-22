package com.livingworlds.botai.kernel;


/** Wi 4.5 (§12.5): the single live mass battle (officer rally). */
final class MassState
{
	final long pairKey;
	final int clanA;
	final int clanB;
	final String rally;
	final int rx;
	final int ry;
	final int rz;
	final long callMs;
	boolean active;
	long startMs;
	int deathsA;
	int deathsB;
	final java.util.Set<Long> assembledA = java.util.concurrent.ConcurrentHashMap.newKeySet();
	final java.util.Set<Long> assembledB = java.util.concurrent.ConcurrentHashMap.newKeySet();
	MassState(long pairKey, int clanA, int clanB, String rally, int rx, int ry, int rz, long callMs)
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
