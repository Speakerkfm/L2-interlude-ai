package com.livingworlds.botai.director;

import java.util.List;

/**
 * Pure world-metric math for the L4 director (TDD §10.1). Game-free: the stand
 * orchestrator feeds windows of incidents and clan power vectors; nothing here
 * touches the gameserver.
 */
public final class WorldMetrics
{
	/** A fight record as seen by the orchestrator: ts, low tier flag, size. */
	public static final class Incident
	{
		public final long ts;
		public final boolean lowTier;
		public final int participants;

		public Incident(long ts, boolean lowTier, int participants)
		{
			this.ts = ts;
			this.lowTier = lowTier;
			this.participants = participants;
		}
	}

	/** One cycle's snapshot the director decides on. */
	public static final class Snapshot
	{
		public final double gini;
		public final double[] clanPower;
		public final int incidentsPerHour;
		public final int lowTierIncidentsPerHour;
		public final int pkSkirmishes24h;
		public final int massBattles24h;
		public final int activeWars;
		public final double playerKillShare;
		public final double encounterRate;

		public Snapshot(double gini, double[] clanPower, int incidentsPerHour, int lowTierIncidentsPerHour, int pkSkirmishes24h, int massBattles24h, int activeWars, double playerKillShare, double encounterRate)
		{
			this.gini = gini;
			this.clanPower = clanPower;
			this.incidentsPerHour = incidentsPerHour;
			this.lowTierIncidentsPerHour = lowTierIncidentsPerHour;
			this.pkSkirmishes24h = pkSkirmishes24h;
			this.massBattles24h = massBattles24h;
			this.activeWars = activeWars;
			this.playerKillShare = playerKillShare;
			this.encounterRate = encounterRate;
		}
	}

	private WorldMetrics()
	{
	}

	/** Gini coefficient over clan power (0 = equality, ~0.75 = one monopoly). */
	public static double gini(double[] power)
	{
		if ((power == null) || (power.length < 2))
		{
			return 0;
		}
		double sum = 0;
		for (double p : power)
		{
			sum += p;
		}
		if (sum <= 0)
		{
			return 0;
		}
		double[] sorted = power.clone();
		java.util.Arrays.sort(sorted);
		double weighted = 0;
		for (int i = 0; i < sorted.length; i++)
		{
			weighted += sorted[i] * (i + 1);
		}
		double n = sorted.length;
		return (2 * weighted) / (n * sum) - (n + 1) / n;
	}

	/** Fights inside the last {@code windowMinutes} normalized to one hour. */
	public static int incidentsPerHour(List<Incident> incidents, long now, int windowMinutes)
	{
		return incidentsPerHour(incidents, now, windowMinutes, false);
	}

	public static int incidentsPerHour(List<Incident> incidents, long now, int windowMinutes, boolean lowTierOnly)
	{
		long from = now - windowMinutes * 60_000L;
		int count = 0;
		for (Incident i : incidents)
		{
			if ((i.ts >= from) && (!lowTierOnly || i.lowTier))
			{
				count++;
			}
		}
		if (windowMinutes <= 60)
		{
			return count; // the window already covers the hour scale
		}
		return (int) Math.round(count * (60.0 / windowMinutes));
	}

	/** §10.4: monitoring only, never an auto-limit. */
	public static boolean killShareAlert(double share, double alertLevel)
	{
		return share >= alertLevel;
	}
}
