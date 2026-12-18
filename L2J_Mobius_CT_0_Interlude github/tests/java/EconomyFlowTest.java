import com.livingworlds.botai.economy.*;

/**
 * Wi 5.3 red harness: war economy flows (TDD §11). Game-free, main()-convention.
 */
public class EconomyFlowTest
{
	static int failures = 0;

	static void check(String name, boolean ok)
	{
		System.out.println((ok ? "PASS " : "FAIL ") + name);
		if (!ok)
		{
			failures++;
		}
	}

	public static void main(String[] args)
	{
		// --- farm share by greed (clamped to chestShareMin..Max) ---
		long low = EconomyFlow.farmShare(1_000_000, 0.0, 0.10, 0.30);
		long high = EconomyFlow.farmShare(1_000_000, 1.0, 0.10, 0.30);
		check("greed 0 -> min share 10%", low == 100_000);
		check("greed 1 -> max share 30%", high == 300_000);
		long mid = EconomyFlow.farmShare(1_000_000, 0.5, 0.10, 0.30);
		check("greed 0.5 -> mid share 20%", mid == 200_000);
		check("monotone in greed", EconomyFlow.farmShare(1_000_000, 0.7, 0.10, 0.30) >= mid);

		// --- compensation grows with level ---
		long c40 = EconomyFlow.compensation(40, 50_000);
		long c70 = EconomyFlow.compensation(70, 50_000);
		check("compensation base at 40", c40 == 50_000);
		check("compensation grows with level", c70 > c40);

		// --- m0 ---
		check("m0 sums bots and chests", EconomyFlow.m0(new long[]
		{ 100, 200 }, new long[]
		{ 500 }) == 800);

		// --- gates ---
		check("no compensation at reserve", !EconomyFlow.canCompensate(90_000, 100_000, 50_000));
		check("compensation above reserve", EconomyFlow.canCompensate(200_000, 100_000, 50_000));

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
