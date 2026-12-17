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

	private final Map<String, Edge> _edges = new HashMap<>();
	/** anchor -> arrival cells (x,y kept as longs) for EMA drift. */
	private final Map<String, List<long[]>> _arrivals = new HashMap<>();

	public void load(Path file)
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
					_arrivals.computeIfAbsent(anchor, k -> new ArrayList<>()).add(new long[]
					{ x, y });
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

	public void save(Path file)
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

	public void edgeSucceeded(String a, String b, long ms)
	{
		final Edge e = _edges.computeIfAbsent(key(a, b), k -> new Edge());
		e.totalMs += ms;
		e.passes++;
	}

	public void edgeFailed(String a, String b)
	{
		final Edge e = _edges.computeIfAbsent(key(a, b), k -> new Edge());
		e.fails++;
		e.lastFailMs = System.currentTimeMillis();
	}

	public long edgeP50Ms(String a, String b)
	{
		final Edge e = _edges.get(key(a, b));
		return (e == null) || (e.passes == 0) ? 0 : e.totalMs / e.passes;
	}

	public int edgeCount(String a, String b)
	{
		final Edge e = _edges.get(key(a, b));
		return e == null ? 0 : e.passes + e.fails;
	}

	public double edgeFailRate(String a, String b)
	{
		final Edge e = _edges.get(key(a, b));
		return e == null ? 0 : e.failRate();
	}

	/** An edge with fail-rate >= 50% and a recent fail is unusable. */
	public boolean edgeBlocked(String a, String b, int failsNeeded)
	{
		final Edge e = _edges.get(key(a, b));
		return (e != null) && (e.fails >= failsNeeded) && (e.failRate() >= 0.5);
	}

	/** Drop blocked verdicts whose last fail is older than ttlMs. */
	public void expireBlocked(long ttlMs)
	{
		final long now = System.currentTimeMillis();
		_edges.values().removeIf(e -> (e.fails > 0) && (e.lastFailMs > 0) && ((now - e.lastFailMs) > ttlMs) && (e.failRate() >= 0.5) && (e.passes == 0));
	}

	public void arrival(String anchor, long x, long y)
	{
		_arrivals.computeIfAbsent(anchor, k -> new ArrayList<>()).add(new long[]
		{ x, y });
	}

	/** EMA drift of the anchor target toward the median arrival cell. */
	public double[] driftedAnchor(String anchor, long baseX, long baseY, double alpha)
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
