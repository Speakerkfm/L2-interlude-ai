package com.livingworlds.botai.director;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Wi 4.10: асинхронный монитор и целитель геодаты (game-free ядро).
 *
 * Потокобезопасность: observe() зовётся из тика ядра, pollAction()/запросы
 * чёрного списка — из потока целителя; общее состояние только в конкурентных
 *Map-ах, без обращений к игровым объектам.
 *
 * Детектор: стояние (< {@code minDelta} юнитов) дольше {@code stuckWindowSec}
 * при travel-намерении = страйк. Страйки эскалируются: NUDGE -> TELEPORT_SAFE
 * (3+) -> DEMOTE (5+). Клетка 512x512 с тремя страйками разных ботов уходит в
 * чёрный список с TTL. Якорные бенчмарки снимаются по retry-TTL.
 */
public class GeoHealer
{
	private static final int CELL = 512;

	private final long _windowMs;
	private final int _minDelta;
	private final long _spotTtlMs;
	private final long _benchRetryMs;
	private final int _demoteStrikes;
	private final GeoLearned _learned;

	private static final class Obs
	{
		int x;
		int y;
		int z;
		long sinceMs;
		boolean traveling;
		int strikes;
	}

	private static final class Cell
	{
		int strikes;
		long untilMs;
	}

	private final Map<Integer, Obs> _obs = new ConcurrentHashMap<>();
	private final Map<Long, Cell> _cells = new ConcurrentHashMap<>();

	public GeoHealer(int stuckWindowSec, int minDelta, int spotBlacklistMin, int anchorBenchRetryMin, int demoteStrikes)
	{
		this(stuckWindowSec, minDelta, spotBlacklistMin, anchorBenchRetryMin, demoteStrikes, null);
	}

	/** learned != null -> stuck strikes also persist into the learned-geo store. */
	public GeoHealer(int stuckWindowSec, int minDelta, int spotBlacklistMin, int anchorBenchRetryMin, int demoteStrikes, GeoLearned learned)
	{
		_windowMs = stuckWindowSec * 1000L;
		_minDelta = minDelta;
		_spotTtlMs = spotBlacklistMin * 60_000L;
		_benchRetryMs = anchorBenchRetryMin * 60_000L;
		_demoteStrikes = Math.max(3, demoteStrikes);
		_learned = learned;
	}

	/** Фидер позиций из тика ядра. */
	public void observe(int botId, int x, int y, int z, boolean traveling, long nowMs)
	{
		final Obs o = _obs.computeIfAbsent(botId, id ->
		{
			final Obs n = new Obs();
			n.x = x;
			n.y = y;
			n.z = z;
			n.sinceMs = nowMs;
			return n;
		});
		final boolean moved = Math.abs(x - o.x) + Math.abs(y - o.y) > _minDelta;
		if (moved || traveling != o.traveling)
		{
			o.x = x;
			o.y = y;
			o.z = z;
			o.sinceMs = nowMs;
			o.traveling = traveling;
		}
	}

	/** Решение по боту; вызывается потоком целителя не чаще периода. */
	public GeoAction pollAction(int botId, long nowMs)
	{
		final Obs o = _obs.get(botId);
		if ((o == null) || !o.traveling || (nowMs - o.sinceMs) < _windowMs)
		{
			return GeoAction.NOOP;
		}
		o.strikes++;
		o.sinceMs = nowMs; // окно перезаряжается — следующий страйк не раньше нового окна
		// 48h-soak: a hardcoded 5 made the healer demote 25 bots/min while
		// keep-warm re-heated 25/min — a churn war that parked ~800 phantom
		// Players in engine memory (heap 3.1g/4g at hour 1.25). Configurable,
		// default 8: only the truly hopeless cool.
		if (o.strikes >= _demoteStrikes)
		{
			return GeoAction.DEMOTE;
		}
		if (o.strikes >= 3)
		{
			return GeoAction.TELEPORT_SAFE;
		}
		strikeCell(o.x, o.y, botId, nowMs);
		return GeoAction.NUDGE;
	}

	private void strikeCell(int x, int y, int botId, long nowMs)
	{
		final long key = cellKey(x, y);
		final Cell c = _cells.computeIfAbsent(key, k ->
		{
			final Cell n = new Cell();
			n.untilMs = -1;
			return n;
		});
		c.strikes++; // консервативно: без дедупликации по ботам — редко и безопасно
		if (c.strikes >= 3)
		{
			c.untilMs = nowMs + _spotTtlMs;
		}
		if (_learned != null)
		{
			// stage 1: the cell identity is shared with GeoLearned (512 units)
			_learned.stuckStrike(x / CELL, y / CELL, nowMs);
		}
	}

	/** Черный ли спот (истёкшие записи игнорируются). */
	public boolean spotBlacklisted(int x, int y, long nowMs)
	{
		final Cell c = _cells.get(cellKey(x, y));
		return (c != null) && (c.untilMs > 0) && (nowMs < c.untilMs);
	}

	/** Активен ли ещё якорный бенчмарк (false = пора дать якорю второй шанс). */
	public boolean anchorBenchActive(String anchorId, long benchedAtMs, long nowMs)
	{
		return (nowMs - benchedAtMs) < _benchRetryMs;
	}

	private static long cellKey(int x, int y)
	{
		return ((long) (x / CELL) << 32) | (y / CELL & 0xFFFFFFFFL);
	}
}
