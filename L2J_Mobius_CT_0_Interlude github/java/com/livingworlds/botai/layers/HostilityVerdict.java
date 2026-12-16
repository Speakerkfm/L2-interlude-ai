package com.livingworlds.botai.layers;

/**
 * §4.3 legality table as one pure call (Wi 2.3). Any single source makes the
 * candidate legal; the reason is the highest-priority source, the grudge
 * boost rides along regardless of which source named the reason. Karma > 0
 * counts as FLAGGED_PK exactly like a combat flag.
 */
public record HostilityVerdict(HostilityReason reason, int grudgeBoost)
{
	public static final HostilityVerdict NONE = new HostilityVerdict(HostilityReason.NONE, 0);

	/**
	 * @param clanWar   engine clan war between the parties
	 * @param grudgeSum open grudge severity against the candidate (Wi 2.1 DAO)
	 * @param contest   both parties contest the same spot key
	 * @param pvpFlag   candidate's combat flag (0/1)
	 * @param ambush    aggression-trait ambush in progress (Wi 2.5 feeds this)
	 * @param karma     candidate's karma (red name)
	 */
	public static HostilityVerdict classify(boolean clanWar, int grudgeSum, boolean contest, int pvpFlag, boolean ambush, int karma)
	{
		if (ambush)
		{
			return new HostilityVerdict(HostilityReason.AMBUSH, cap(grudgeSum));
		}
		if (grudgeSum > 0)
		{
			return new HostilityVerdict(HostilityReason.GRUDGE, cap(grudgeSum));
		}
		if (clanWar)
		{
			return new HostilityVerdict(HostilityReason.CLAN_WAR, cap(grudgeSum));
		}
		if (contest)
		{
			return new HostilityVerdict(HostilityReason.SPOT_CONTEST, cap(grudgeSum));
		}
		if ((pvpFlag > 0) || (karma > 0))
		{
			return new HostilityVerdict(HostilityReason.FLAGGED_PK, cap(grudgeSum));
		}
		return NONE;
	}

	private static int cap(int severitySum)
	{
		return Math.min(5, Math.max(0, severitySum));
	}
}
