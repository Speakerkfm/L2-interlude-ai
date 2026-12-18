import com.livingworlds.botai.director.ActivityWindows;

/**
 * Wi 4.8 red harness (§9.5 окна активности): классификация часов,
 * доля «спящих» ночью, масс-события только в прайм, нижний пояс
 * круглосуточно с плотностью дня/ночи.
 */
public class ActivityWindowsTest
{
	static int _fails = 0;

	static void check(String name, boolean cond, String detail)
	{
		System.out.println((cond ? "PASS " : "FAIL ") + name + (detail == null ? "" : ": " + detail));
		if (!cond)
		{
			_fails++;
		}
	}

	public static void main(String[] args)
	{
		// prime 18..23 (config defaults), night sleep share 0.5 (40-60% band)
		final var w = new ActivityWindows(18, 23, 0.5);

		check("prime-classified", w.classify(19) == ActivityWindows.PRIME, "hour 19 must be PRIME");
		check("night-classified", w.classify(3) == ActivityWindows.NIGHT, "hour 3 must be NIGHT");
		check("day-classified", w.classify(12) == ActivityWindows.DAY, "hour 12 must be DAY");
		check("wrap-midnight", w.classify(22) == ActivityWindows.PRIME && w.classify(2) == ActivityWindows.NIGHT, "22 prime / 2 night");

		// §9.5: массовые события — только в прайм
		check("mass-prime-ok", w.massAllowed(19), "mass events allowed in prime");
		check("mass-day-blocked", !w.massAllowed(12), "no mass events outside prime");
		check("mass-night-blocked", !w.massAllowed(3), "no mass events at night");

		// §9.5: ночь 40-60% спящих
		final double s = w.sleepShare(3);
		check("sleep-band", s >= 0.4 && s <= 0.6, "night sleep share in 40-60%, got " + s);
		check("sleep-day-low", w.sleepShare(12) < 0.1, "day sleep share low");

		// §9.5: нижний пояс — круглосуточно, день плотнее
		check("lowerband-roundclock", w.lowerBandDensity(3) > 0.0, "lower band alive at night");
		check("lowerband-denser-by-day", w.lowerBandDensity(12) > w.lowerBandDensity(3), "day denser than night");

		System.out.println(_fails == 0 ? "ActivityWindowsTest OK" : "ActivityWindowsTest FAILED (" + _fails + ")");
		System.exit(_fails == 0 ? 0 : 1);
	}
}
