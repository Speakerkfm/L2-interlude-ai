package com.livingworlds.botai.director;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Wi 5.6: persistent learned-geo store — proven route edges, blocked cells
 * with TTL, arrival cells for anchor drift. Game-free json persistence.
 */
public final class GeoLearned
{
	/** A routing anchor point. */
	public static final class Anchor
	{
		public final String name;
		public final int x;
		public final int y;
		public final int z;

		public Anchor(String name, int x, int y, int z)
		{
			this.name = name;
			this.x = x;
			this.y = y;
			this.z = z;
		}
	}

	private static final class Edge
	{
		long totalMs = 0;
		int passes = 0;
		int fails = 0;
		long lastFailMs = 0;

		double failRate()
		{
			return (passes + fails) == 0 ? 0 : (double) fails / (passes + fails);
		}
	}

	private static final class Stuck
	{
		int strikes = 0;
		long lastMs = 0;
	}

	private static final class Escape
	{
		int frees = 0;
	}

	private final Map<String, Edge> _edges = new HashMap<>();
	/** anchor -> arrival cells (x,y kept as longs) for EMA drift. */
	private final Map<String, List<long[]>> _arrivals = new HashMap<>();
	/** §10: arrivals kept per anchor (the rolling drift window). */
	private static final int ARRIVALS_KEPT = 16;
	/** "cx|cy" -> strikes (512-cell identity, objects = trees/fences pockets). */
	private final Map<String, Stuck> _stuck = new HashMap<>();
	/** "cx|cy>dx,dy" -> times this displacement freed a wedged bot. */
	private final Map<String, Escape> _escapes = new HashMap<>();

	public synchronized void load(Path file)
	{
		_edges.clear();
		_arrivals.clear();
		if (!Files.exists(file))
		{
			return;
		}
		try
		{
			final String text = Files.readString(file);
			final java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{[^{}]*\\}").matcher(text);
			// minimal line-based parse: {"edge":"a|b","ms":9000,"passes":2,"fails":0,"lastFail":0}
			for (String line : text.split("\\R"))
			{
				line = line.trim();
				if (line.contains("\"edge\":\""))
				{
					final String edge = extract(line, "\"edge\":\"", "\"");
					final Edge e = new Edge();
					e.totalMs = Long.parseLong(extract(line, "\"ms\":", ","));
					e.passes = Integer.parseInt(extract(line, "\"passes\":", ","));
					e.fails = Integer.parseInt(extract(line, "\"fails\":", ","));
					e.lastFailMs = Long.parseLong(extract(line, "\"lastFail\":", "}"));
					_edges.put(edge, e);
				}
				else if (line.contains("\"arrival\":\""))
				{
					final String anchor = extract(line, "\"arrival\":\"", "\"");
					final long x = Long.parseLong(extract(line, "\"x\":", ","));
					final long y = Long.parseLong(extract(line, "\"y\":", "}"));
					arrival(anchor, x, y); // the §10 cap applies on load too
				}
				else if (line.contains("\"stuck\":\""))
				{
					final Stuck s = new Stuck();
					s.strikes = Integer.parseInt(extract(line, "\"strikes\":", ","));
					s.lastMs = Long.parseLong(extract(line, "\"last\":", "}"));
					_stuck.put(extract(line, "\"stuck\":\"", "\""), s);
				}
				else if (line.contains("\"esc\":\""))
				{
					final Escape e = new Escape();
					e.frees = Integer.parseInt(extract(line, "\"frees\":", "}"));
					_escapes.put(extract(line, "\"esc\":\"", "\""), e);
				}
			}
		}
		catch (IOException ignored)
		{
		}
	}

	private static String extract(String line, String from, String to)
	{
		final int a = line.indexOf(from) + from.length();
		final int b = line.indexOf(to, a);
		return line.substring(a, b < 0 ? line.length() : b);
	}

	public synchronized void save(Path file)
	{
		final StringBuilder sb = new StringBuilder();
		final TreeMap<String, Edge> sorted = new TreeMap<>(_edges);
		for (Map.Entry<String, Edge> e : sorted.entrySet())
		{
			sb.append("{\"edge\":\"").append(e.getKey()).append("\",\"ms\":").append(e.getValue().totalMs).append(",\"passes\":").append(e.getValue().passes).append(",\"fails\":").append(e.getValue().fails).append(",\"lastFail\":").append(e.getValue().lastFailMs).append("}\n");
		}
		final TreeMap<String, List<long[]>> sortedA = new TreeMap<>(_arrivals);
		for (Map.Entry<String, List<long[]>> a : sortedA.entrySet())
		{
			for (long[] cell : a.getValue())
			{
				sb.append("{\"arrival\":\"").append(a.getKey()).append("\",\"x\":").append(cell[0]).append(",\"y\":").append(cell[1]).append("}\n");
			}
		}
		final TreeMap<String, Stuck> sortedS = new TreeMap<>(_stuck);
		for (Map.Entry<String, Stuck> s : sortedS.entrySet())
		{
			sb.append("{\"stuck\":\"").append(s.getKey()).append("\",\"strikes\":").append(s.getValue().strikes).append(",\"last\":").append(s.getValue().lastMs).append("}\n");
		}
		final TreeMap<String, Escape> sortedE = new TreeMap<>(_escapes);
		for (Map.Entry<String, Escape> e : sortedE.entrySet())
		{
			sb.append("{\"esc\":\"").append(e.getKey()).append("\",\"frees\":").append(e.getValue().frees).append("}\n");
		}
		try
		{
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.writeString(file, sb.toString());
		}
		catch (IOException ignored)
		{
		}
	}

	public synchronized void edgeSucceeded(String a, String b, long ms)
	{
		final Edge e = _edges.computeIfAbsent(key(a, b), k -> new Edge());
		e.totalMs += ms;
		e.passes++;
	}

	public synchronized void edgeFailed(String a, String b)
	{
		final Edge e = _edges.computeIfAbsent(key(a, b), k -> new Edge());
		e.fails++;
		e.lastFailMs = System.currentTimeMillis();
	}

	public synchronized long edgeP50Ms(String a, String b)
	{
		final Edge e = _edges.get(key(a, b));
		return (e == null) || (e.passes == 0) ? 0 : e.totalMs / e.passes;
	}

	public synchronized int edgeCount(String a, String b)
	{
		final Edge e = _edges.get(key(a, b));
		return e == null ? 0 : e.passes + e.fails;
	}

	public synchronized double edgeFailRate(String a, String b)
	{
		final Edge e = _edges.get(key(a, b));
		return e == null ? 0 : e.failRate();
	}

	/** An edge with fail-rate >= 50% and a recent fail is unusable. */
	public synchronized boolean edgeBlocked(String a, String b, int failsNeeded)
	{
		final Edge e = _edges.get(key(a, b));
		return (e != null) && (e.fails >= failsNeeded) && (e.failRate() >= 0.5);
	}

	/** Drop blocked verdicts whose last fail is older than ttlMs. */
	public synchronized void expireBlocked(long ttlMs)
	{
		final long now = System.currentTimeMillis();
		_edges.values().removeIf(e -> (e.fails > 0) && (e.lastFailMs > 0) && ((now - e.lastFailMs) > ttlMs) && (e.failRate() >= 0.5) && (e.passes == 0));
	}

	public synchronized void arrival(String anchor, long x, long y)
	{
		// §10 map-growth: the drift signal needs the RECENT landing cells, not
		// every one since the beginning — keep a rolling window per anchor.
		final List<long[]> cells = _arrivals.computeIfAbsent(anchor, k -> new ArrayList<>());
		if (cells.size() >= ARRIVALS_KEPT)
		{
			cells.remove(0);
		}
		cells.add(new long[]
		{ x, y });
	}

	/** Stage 1: a bot wedged in this 512-cell — strikes persist across runs. */
	public synchronized void stuckStrike(int cx, int cy, long nowMs)
	{
		final Stuck s = _stuck.computeIfAbsent(cx + "|" + cy, k -> new Stuck());
		s.strikes++;
		s.lastMs = nowMs;
	}

	/** True when 3+ strikes landed recently — reject nudge targets here.
	 * nowMs is explicit (the healer convention) so tests can use synthetic time. */
	public synchronized boolean stuckBlocked(int cx, int cy, long nowMs, long ttlMs)
	{
		final Stuck s = _stuck.get(cx + "|" + cy);
		return (s != null) && (s.strikes >= 3) && ((nowMs - s.lastMs) < ttlMs);
	}

	/** Stage 2: displacement (dx,dy) freed a wedged bot at this cell. */
	public synchronized void escapeFreed(int cx, int cy, int dx, int dy)
	{
		_escapes.computeIfAbsent(cx + "|" + cy + ">" + dx + "," + dy, k -> new Escape()).frees++;
	}

	/** The displacement that freed the most bots at this cell, or null. */
	public synchronized int[] bestEscape(int cx, int cy)
	{
		final String prefix = cx + "|" + cy + ">";
		int[] best = null;
		int bestFrees = 0;
		for (Map.Entry<String, Escape> e : _escapes.entrySet())
		{
			if (e.getKey().startsWith(prefix) && (e.getValue().frees > bestFrees))
			{
				final String vec = e.getKey().substring(prefix.length());
				final int comma = vec.indexOf(',');
				best = new int[]
				{
					Integer.parseInt(vec.substring(0, comma)), Integer.parseInt(vec.substring(comma + 1))
				};
				bestFrees = e.getValue().frees;
			}
		}
		return best;
	}

	/** EMA drift of the anchor target toward the median arrival cell. */
	public synchronized double[] driftedAnchor(String anchor, long baseX, long baseY, double alpha)
	{
		final List<long[]> cells = _arrivals.get(anchor);
		double x = baseX;
		double y = baseY;
		if ((cells != null) && !cells.isEmpty())
		{
			for (long[] c : cells)
			{
				x += alpha * (c[0] - x);
				y += alpha * (c[1] - y);
			}
		}
		return new double[]
		{ x, y };
	}

	private static String key(String a, String b)
	{
		return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
	}
}
