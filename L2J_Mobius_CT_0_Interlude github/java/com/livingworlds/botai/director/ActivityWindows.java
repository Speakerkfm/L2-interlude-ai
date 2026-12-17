package com.livingworlds.botai.director;

/**
 * Wi 4.8 (§9.5): окна активности региона. Часы суток делятся на прайм
 * (максимум активности, все «горячие» события режиссёра), день и ночь;
 * ночь уводит долю ботов в «спящий» режим (шопы/афк в городах), массовые
 * события вне прайма не ставятся — каждое должно быть наблюдаемо живыми
 * игроками. Нижний пояс (20–76) живёт круглосуточно, днём плотнее:
 * PvP-фон не осушается в ожидании прайма.
 *
 * Game-free: чистая арифметика над часами, тестируется харнессом.
 */
public class ActivityWindows
{
	public static final int PRIME = 2;
	public static final int DAY = 1;
	public static final int NIGHT = 0;

	private final int _start;
	private final int _end;
	private final double _nightSleep;

	/**
	 * @param startHour  первый час прайма включительно (0–23)
	 * @param endHour    последний час прайма включительно (0–23), окно может
	 *                   переходить через полночь (18..23 и 21..4 — валидны)
	 * @param nightSleep доля спящих ночью (§9.5: 0.40–0.60)
	 */
	public ActivityWindows(int startHour, int endHour, double nightSleep)
	{
		_start = Math.floorMod(startHour, 24);
		_end = Math.floorMod(endHour, 24);
		_nightSleep = Math.min(1.0, Math.max(0.0, nightSleep));
	}

	/** Классификация часа: PRIME / DAY / NIGHT. */
	public int classify(int hour)
	{
		final int h = Math.floorMod(hour, 24);
		if (inPrime(h))
		{
			return PRIME;
		}
		// «Ночь» — 6 часов после закрытия прайма (шопы/афк, экономия CPU);
		// остальное — день (фермерский фон §9.5).
		final int afterEnd = Math.floorMod(h - (_end + 1), 24);
		return (afterEnd < 6) ? NIGHT : DAY;
	}

	/** §9.5: массовые события ставятся только в прайм. */
	public boolean massAllowed(int hour)
	{
		return classify(hour) == PRIME;
	}

	/** Доля «спящих» в данный час (ночь → nightSleep, иначе почти ноль). */
	public double sleepShare(int hour)
	{
		return classify(hour) == NIGHT ? _nightSleep : 0.0;
	}

	/**
	 * Плотность активности нижнего пояса (20–76): круглосуточно, днём
	 * плотнее (×1.0 день/прайм, ×0.5 ночь).
	 */
	public double lowerBandDensity(int hour)
	{
		return classify(hour) == NIGHT ? 0.5 : 1.0;
	}

	private boolean inPrime(int h)
	{
		return span(h) >= 0;
	}

	/** Позиция часа внутри прайм-окна; -1 — вне окна. Окно может заворачивать за полночь. */
	private int span(int h)
	{
		if (_start <= _end)
		{
			return (h >= _start && h <= _end) ? h - _start : -1;
		}
		return (h >= _start || h <= _end) ? ((h >= _start ? h - _start : h + 24 - _start)) : -1;
	}
}
