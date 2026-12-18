package com.livingworlds.botai.director;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic anti-snowball and swing decisions (TDD §10.2-10.3, §10.5: no
 * LLM, incentives only). Game-free decision core; the stand orchestrator
 * applies the returned actions through existing channels (brief fields,
 * hunts, spot bonuses).
 */
public final class WorldDirector
{
	public enum ActionType
	{
		/** Brief of a neighbour clan gets the "threat" field pointing at the leader. */
		THREAT_BRIEF,
		/** Double-drop window on the weakest clan's anchor. */
		HOT_SPOT,
		/** Two pretenders placed on one epic hunt. */
		DOUBLE_WAR,
		/** Rare-drop rumour pulling clans to an anchor. */
		RUMOR,
		/** Reinforced mercenary contract. */
		MERCENARY_CALL
	}

	public static final class Action
	{
		public final ActionType type;
		/** Clan index the action is about (-1 for world events). */
		public final int clanId;
		/** Anchor/hunt id for spot-shaped events, else empty. */
		public final String target;

		public Action(ActionType type, int clanId, String target)
		{
			this.type = type;
			this.clanId = clanId;
			this.target = target;
		}
	}

	private final double _giniAlert;
	private final int _maxEvents;
	private boolean _eventActive = false;

	public WorldDirector(double giniAlert, int maxConcurrentEvents)
	{
		_giniAlert = giniAlert;
		_maxEvents = Math.max(1, maxConcurrentEvents);
	}

	/**
	 * One director cycle. Snowball regime (gini over alert, or the leader far
	 * above the pack) injects threat briefs and spotlights the weakest; a KPI
	 * deficit otherwise schedules at most one swing event.
	 */
	public List<Action> decide(WorldMetrics.Snapshot s)
	{
		List<Action> out = new ArrayList<>();
		boolean snowball = s.gini > _giniAlert;
		if (snowball && (s.clanPower != null) && (s.clanPower.length >= 2))
		{
			int top = topClan(s.clanPower);
			int weak = weakestClan(s.clanPower);
			for (int c = 0; c < s.clanPower.length; c++)
			{
				if ((c != top) && (c != weak))
				{
					out.add(new Action(ActionType.THREAT_BRIEF, c, String.valueOf(top)));
				}
			}
			if (eventSlotFree())
			{
				out.add(new Action(ActionType.HOT_SPOT, weak, ""));
				_eventActive = true;
			}
			return out;
		}
		// calm world: only a KPI deficit may raise one event
		if (eventSlotFree())
		{
			ActionType pick = pickByDeficit(s);
			if (pick != null)
			{
				out.add(new Action(pick, -1, ""));
				_eventActive = true;
			}
		}
		return out;
	}

	/** Stand orchestrator clears the slot when the event's natural window ends. */
	public void eventFinished()
	{
		_eventActive = false;
	}

	private boolean eventSlotFree()
	{
		return !_eventActive;
	}

	private ActionType pickByDeficit(WorldMetrics.Snapshot s)
	{
		// starved mass battles and skirmishes are the strongest content signal
		if (s.massBattles24h == 0)
		{
			return ActionType.DOUBLE_WAR;
		}
		if (s.encounterRate < 0.2)
		{
			return ActionType.RUMOR;
		}
		return null;
	}

	private static int topClan(double[] power)
	{
		int top = 0;
		for (int i = 1; i < power.length; i++)
		{
			if (power[i] > power[top])
			{
				top = i;
			}
		}
		return top;
	}

	private static int weakestClan(double[] power)
	{
		int weak = 0;
		for (int i = 1; i < power.length; i++)
		{
			if (power[i] < power[weak])
			{
				weak = i;
			}
		}
		return weak;
	}
}
