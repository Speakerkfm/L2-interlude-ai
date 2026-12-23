package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToLongFunction;

/**
 * BOT-2026-071: the status race the bots themselves see. Pure math, the Java port of the exporter's
 * scripts/status_index.py (M51): per-bot percentile ranks over six equal components (gear, clan,
 * infamy, party, level, wealth), the composite score, the population gini and the rank ladder.
 * Game-free by design: the manager feeds raw numbers per pass, nothing here reads the world.
 *
 * <p>The rank pass writes the result back onto every bot (score, rank, delta), so any decision
 * reads its own place directly - like a player keeping the leaderboard open (the owner's
 * reformulation: no chat mechanics, knowledge never older than one rank pass).
 */
public final class StatusRace
{
	/** The six components, equal weight; a missing one counts as the bottom rank. */
	public static final int COMPONENTS = 6;

	/** One bot's rivals (BOT-2026-073): the nearest ladder positions, and how many run above it. */
	public static final class Rivals
	{
		/** The rivals' ids, nearest ladder positions first, at most {@link #RIVALS_MAX}. */
		public final long[] ids;
		/** How many of them run above the bot - the pressure it feels. */
		public final int ahead;

		/**
		 * Creates the rivals.
		 * @param ids the rivals' ids (copied, never stored as given)
		 * @param ahead how many of them run above the bot
		 */
		public Rivals(long[] ids, int ahead)
		{
			this.ids = (ids == null) ? new long[0] : ids.clone();
			this.ahead = Math.max(0, ahead);
		}
	}

	/** How many rivals a bot tracks (BOT-2026-073). */
	public static final int RIVALS_MAX = 3;

	/** One bot's raw inputs; compute() fills score and rank. */
	public static final class Entry
	{
		public final long id;
		public final int gearTier;
		public final int level;
		public final long adena;
		public final int clanLevel;
		public final int infamy; // its PK count: the dark side of dueling fame
		public final long expIntoLevel; // its progress into the current level (the Veteran tie-break)
		public final boolean party;
		public double score;
		public int rank;

		/**
		 * Creates the entry.
		 * @param id the bot's stable id (the ladder's tie-break)
		 * @param gearTier its gear tier
		 * @param level its level
		 * @param adena its pocket adena
		 * @param clanLevel its clan's level, 0 for none
		 * @param infamy its PK count
		 * @param expIntoLevel its experience progress into the current level
		 * @param party whether it hunts in a party
		 */
		public Entry(long id, int gearTier, int level, long adena, int clanLevel, int infamy, long expIntoLevel, boolean party)
		{
			this.id = id;
			this.gearTier = gearTier;
			this.level = level;
			this.adena = adena;
			this.clanLevel = clanLevel;
			this.infamy = infamy;
			this.expIntoLevel = expIntoLevel;
			this.party = party;
		}
	}

	private StatusRace()
	{
	}

	/**
	 * Ranks the whole population: percentile ranks per component (ties share the mean position,
	 * the same semantics as the python etalon), the equal-weight composite, then the ladder order
	 * (score descending, ties stable by id). A single bot ranks first with a bottom score.
	 * @param entries the population, filled in place
	 * @return the gini of the composite scores
	 */
	public static double compute(List<Entry> entries)
	{
		final int n = entries.size();
		if (n == 0)
		{
			return 0.0;
		}
		final double[] gear = componentRanks(entries, e -> e.gearTier);
		final double[] clan = componentRanks(entries, e -> e.clanLevel);
		final double[] infamy = componentRanks(entries, e -> e.infamy);
		final double[] party = componentRanks(entries, e -> e.party ? 1L : 0L);
		final double[] level = componentRanks(entries, e -> e.level);
		final double[] wealth = componentRanks(entries, e -> e.adena);
		final double[] scores = new double[n];
		for (int i = 0; i < n; i++)
		{
			scores[i] = (gear[i] + clan[i] + infamy[i] + party[i] + level[i] + wealth[i]) / COMPONENTS;
			entries.get(i).score = scores[i];
		}
		ladderRanks(entries, scores);
		return gini(scores);
	}

	/**
	 * BOT-2026-073: a bot's rivals are the nearest positions on the ladder it already knows - one
	 * to three of them, the ones just above first, then the ones just below. Nothing is stored:
	 * the rivals move with the ladder every pass, so a bot that was passed feels it at once.
	 * @param entries the population in ladder order (rank ascending, as a sort by the compute()
	 *            ranks gives it - positions are list indices here, not rank fields)
	 * @param id the bot whose rivals are wanted
	 * @return its rivals (empty when the bot or the ladder is not there)
	 */
	public static Rivals rivalsOf(List<Entry> entries, long id)
	{
		final int n = entries.size();
		final int mine = ladderIndexOf(entries, id);
		if ((mine < 0) || (n < 2))
		{
			return new Rivals(new long[0], 0);
		}
		final long[] ids = new long[RIVALS_MAX];
		int picked = 0;
		int ahead = 0;
		for (int step = 1; step <= RIVALS_MAX; step++)
		{
			final int above = mine - step;
			if ((picked < RIVALS_MAX) && (above >= 0))
			{
				ids[picked] = entries.get(above).id;
				picked++;
				ahead++;
			}
			final int below = mine + step;
			if ((picked < RIVALS_MAX) && (below < n))
			{
				ids[picked] = entries.get(below).id;
				picked++;
			}
		}
		return new Rivals(java.util.Arrays.copyOf(ids, picked), ahead);
	}

	/**
	 * Where a bot sits in the ladder-ordered list.
	 * @param entries the population in ladder order
	 * @param id the bot's id
	 * @return its index, -1 when it is not there
	 */
	private static int ladderIndexOf(List<Entry> entries, long id)
	{
		for (int i = 0; i < entries.size(); i++)
		{
			if (entries.get(i).id == id)
			{
				return i;
			}
		}
		return -1;
	}

	/**
	 * The gini over the composite scores: 0 for empty or single, uniform is 0, one-hog near 1.
	 * The sorted form of sum(|xi-xj|)/(2*n^2*mean), O(n log n), identical math to the etalon.
	 * @param scores the composite scores
	 * @return the gini
	 */
	public static double gini(double[] scores)
	{
		final int n = scores.length;
		if (n < 2)
		{
			return 0.0;
		}
		final double[] xs = scores.clone();
		Arrays.sort(xs);
		double total = 0.0;
		for (double x : xs)
		{
			total += x;
		}
		if (total <= 0.0)
		{
			return 0.0;
		}
		double weighted = 0.0;
		for (int i = 0; i < n; i++)
		{
			weighted += (2 * (i + 1) - n - 1) * xs[i];
		}
		return weighted / (n * total);
	}

	/**
	 * The delta a bot sees when the pass rewrites its rank: positive means it climbed.
	 * @param previousRank its rank before this pass (0 when it had none yet)
	 * @param currentRank its rank after this pass
	 * @return previousRank - currentRank
	 */
	public static int delta(int previousRank, int currentRank)
	{
		return previousRank - currentRank;
	}

	/** A component's crown is only worn over an actual achievement, never over an empty one. */
	private static final int NONE = 0;

	/** The Veteran: the most progressed, level first then progress into the level, ties by id. */
	private static final Comparator<Entry> VETERAN_ORDER = Comparator.comparingLong((Entry e) -> e.level).thenComparingLong(e -> e.expIntoLevel).thenComparingLong(e -> e.id);

	/** The Tycoon: the most adena held, ties by id. */
	private static final Comparator<Entry> TYCOON_ORDER = Comparator.comparingLong((Entry e) -> e.adena).thenComparingLong(e -> e.id);

	/** The Dreadful: the most players killed unflagged, ties by id. */
	private static final Comparator<Entry> DREADFUL_ORDER = Comparator.comparingInt((Entry e) -> e.infamy).thenComparingLong(e -> e.id);

	/**
	 * The visible crowns of the race (BOT-2026-068), granted from the same pass: the Champion
	 * leads the composite, the Veteran is the most progressed, the Tycoon holds the most adena
	 * (only when someone actually holds any) and the Dreadful has killed the most players
	 * unflagged (only when anyone has). Ties stay stable by id, and a lost top means the crown
	 * simply is not in the map anymore - the caller clears what it granted last time.
	 * @param entries the population, ranked by a previous compute() call
	 * @return bot id to title, never null, empty for an empty population
	 */
	public static java.util.Map<Long, String> titles(List<Entry> entries)
	{
		final java.util.Map<Long, String> crowns = new java.util.concurrent.ConcurrentHashMap<>();
		if (entries.isEmpty())
		{
			return crowns;
		}
		Entry champion = null;
		for (Entry entry : entries)
		{
			if ((champion == null) || (entry.rank < champion.rank))
			{
				champion = entry;
			}
		}
		crown(crowns, champion, "Champion");
		crown(crowns, java.util.Collections.max(entries, VETERAN_ORDER), "Veteran");
		final Entry tycoon = java.util.Collections.max(entries, TYCOON_ORDER);
		if (tycoon.adena > NONE)
		{
			crown(crowns, tycoon, "Tycoon");
		}
		final Entry dreadful = java.util.Collections.max(entries, DREADFUL_ORDER);
		if (dreadful.infamy > NONE)
		{
			crown(crowns, dreadful, "Dreadful");
		}
		return crowns;
	}

	/**
	 * Grants a crown unless the same bot already wears a stronger one (Champion outranks all).
	 * @param crowns where the crown lands
	 * @param holder the component's holder
	 * @param title the crown's title
	 */
	private static void crown(java.util.Map<Long, String> crowns, Entry holder, String title)
	{
		if (!crowns.containsKey(holder.id))
		{
			crowns.put(holder.id, title);
		}
	}

	/**
	 * Percentile ranks of one component: sorted by (value, id), ties share the mean position.
	 * @param entries the population
	 * @param value the component extractor
	 * @return per-entry rank in [0,1]
	 */
	private static double[] componentRanks(List<Entry> entries, ToLongFunction<Entry> value)
	{
		final int n = entries.size();
		final double[] ranks = new double[n];
		if (n <= 1)
		{
			return ranks; // a lone bot is the bottom of its own scale, like the etalon
		}
		final Integer[] order = new Integer[n];
		for (int i = 0; i < n; i++)
		{
			order[i] = i;
		}
		final List<Entry> list = entries;
		final ToLongFunction<Entry> read = value;
		Arrays.sort(order, Comparator.<Integer> comparingLong(i -> read.applyAsLong(list.get(i))).thenComparingLong(i -> list.get(i).id));
		int i = 0;
		while (i < n)
		{
			int j = i;
			final long vi = read.applyAsLong(list.get(order[i].intValue()));
			while ((j + 1 < n) && (read.applyAsLong(list.get(order[j + 1].intValue())) == vi))
			{
				j++;
			}
			final double meanRank = (i + j) / 2.0 + 1.0; // 1-based mean position of the tie block
			for (int k = i; k <= j; k++)
			{
				ranks[order[k].intValue()] = (meanRank - 1.0) / (n - 1);
			}
			i = j + 1;
		}
		return ranks;
	}

	/**
	 * The ladder: score descending, ties stable by id; ranks are 1-based positions.
	 * @param entries the population
	 * @param scores their composite scores, same indexing
	 */
	private static void ladderRanks(List<Entry> entries, double[] scores)
	{
		final int n = entries.size();
		final Integer[] order = new Integer[n];
		for (int i = 0; i < n; i++)
		{
			order[i] = i;
		}
		final List<Entry> list = entries;
		final double[] sc = scores;
		Arrays.sort(order, (a, b) ->
		{
			final int byScore = Double.compare(sc[b.intValue()], sc[a.intValue()]);
			return (byScore != 0) ? byScore : Long.compare(list.get(a.intValue()).id, list.get(b.intValue()).id);
		});
		for (int position = 0; position < n; position++)
		{
			list.get(order[position].intValue()).rank = position + 1;
		}
	}

	/**
	 * Convenience for the pass: an entry list sized to the population.
	 * @param expectedSize the population size
	 * @return a new list
	 */
	public static List<Entry> newList(int expectedSize)
	{
		return new ArrayList<>(expectedSize);
	}
}
