/*
 * M52/BOT-2026-062 acceptance harness: the scroll-buy decision must aim at the
 * level the bot actually targets (Enchanting.target), not just the safe level —
 * the gambler's weapon push to +5 is bought at the trader/vendor too, armor
 * stays safe-only, and pieces that cannot want a scroll are left out.
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 */
public class EnchantScrollBuyTest
{
	private static int _failures = 0;

	private static void check(String name, boolean ok, String detail)
	{
		if (!ok)
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	private static final org.l2jmobius.gameserver.livingpop.LivingGear.Piece WEAPON_D = new org.l2jmobius.gameserver.livingpop.LivingGear.Piece(6370, "Bone Staff", org.l2jmobius.gameserver.livingpop.LivingGear.Kind.WEAPON, 1, "BLUNT", true, false, false, 20, 21, 0, 0, 1000L);
	private static final org.l2jmobius.gameserver.livingpop.LivingGear.Piece CHEST_D = new org.l2jmobius.gameserver.livingpop.LivingGear.Piece(352, "Leather Tunic", org.l2jmobius.gameserver.livingpop.LivingGear.Kind.CHEST, 1, "LIGHT", false, false, false, 20, 0, 30, 0, 500L);
	private static final org.l2jmobius.gameserver.livingpop.LivingGear.Piece ROBE_D = new org.l2jmobius.gameserver.livingpop.LivingGear.Piece(433, "Tunic of Magic", org.l2jmobius.gameserver.livingpop.LivingGear.Kind.CHEST, 1, "ROBE", false, false, true, 20, 0, 30, 0, 500L);
	private static final org.l2jmobius.gameserver.livingpop.LivingGear.Piece SHIELD_D = new org.l2jmobius.gameserver.livingpop.LivingGear.Piece(18, "Wooden Shield", org.l2jmobius.gameserver.livingpop.LivingGear.Kind.SHIELD, 1, "SHIELD", false, false, false, 0, 0, 30, 0, 100L);

	/** A plain items view: id -> piece. */
	private static final class View implements org.l2jmobius.gameserver.livingpop.LivingGear.Items
	{
		private final java.util.Map<Integer, org.l2jmobius.gameserver.livingpop.LivingGear.Piece> _byId = new java.util.HashMap<>();

		View(org.l2jmobius.gameserver.livingpop.LivingGear.Piece... pieces)
		{
			for (org.l2jmobius.gameserver.livingpop.LivingGear.Piece p : pieces)
			{
				_byId.put(p.itemId(), p);
			}
		}

		@Override
		public org.l2jmobius.gameserver.livingpop.LivingGear.Piece piece(int itemId)
		{
			return _byId.get(itemId);
		}
	}

	private static java.util.Map<org.l2jmobius.gameserver.livingpop.LivingGear.Slot, Integer> gear(Object... slotId)
	{
		final java.util.Map<org.l2jmobius.gameserver.livingpop.LivingGear.Slot, Integer> gear = new java.util.LinkedHashMap<>();
		for (int i = 0; i < slotId.length; i += 2)
		{
			gear.put((org.l2jmobius.gameserver.livingpop.LivingGear.Slot) slotId[i], (Integer) slotId[i + 1]);
		}
		return gear;
	}

	private static long want(java.util.Map<Integer, Long> wanted, int scroll)
	{
		return wanted.getOrDefault(scroll, 0L);
	}

	public static void main(String[] args)
	{
		final org.l2jmobius.gameserver.livingpop.LivingGear.Items view = new View(WEAPON_D, CHEST_D, ROBE_D, SHIELD_D);
		final java.util.function.IntUnaryOperator atZero = id -> 0;
		final java.util.function.IntUnaryOperator atThree = id -> 3;

		// 1. a plain bot: weapon and chest to their safe level, nothing else
		java.util.Map<Integer, Long> w = org.l2jmobius.gameserver.livingpop.Enchanting.wantedScrolls(gear(org.l2jmobius.gameserver.livingpop.LivingGear.Slot.WEAPON, 6370, org.l2jmobius.gameserver.livingpop.LivingGear.Slot.CHEST, 352, org.l2jmobius.gameserver.livingpop.LivingGear.Slot.SHIELD, 18), view, atZero, false, true);
		check("plain-weapon-safe", want(w, 955) == 3L, "D weapon +0 wants 3 weapon scrolls to +3, got " + want(w, 955));
		check("plain-chest-safe", want(w, 956) == 3L, "D chest +0 wants 3 armor scrolls, got " + want(w, 956));
		check("shield-excluded", want(w, 18) == 0L && !w.containsKey(18), "a shield is never enchanted");

		// 2. a gambler that affords the loss: its weapon goes to the gamble target
		w = org.l2jmobius.gameserver.livingpop.Enchanting.wantedScrolls(gear(org.l2jmobius.gameserver.livingpop.LivingGear.Slot.WEAPON, 6370, org.l2jmobius.gameserver.livingpop.LivingGear.Slot.CHEST, 352), view, atZero, true, true);
		check("gambler-weapon-gamble", want(w, 955) == 5L, "gambler +0 weapon wants 5 to GAMBLE_TARGET, got " + want(w, 955));
		check("gambler-armor-stays-safe", want(w, 956) == 3L, "armor never gambles: 3, got " + want(w, 956));

		// 3. a gambler that cannot afford the loss: safe only
		w = org.l2jmobius.gameserver.livingpop.Enchanting.wantedScrolls(gear(org.l2jmobius.gameserver.livingpop.LivingGear.Slot.WEAPON, 6370), view, atZero, true, false);
		check("gambler-no-backup-safe", want(w, 955) == 3L, "without a backup weapon the gambler stays at +3, got " + want(w, 955));

		// 4. from a level already: only the rest is bought
		w = org.l2jmobius.gameserver.livingpop.Enchanting.wantedScrolls(gear(org.l2jmobius.gameserver.livingpop.LivingGear.Slot.WEAPON, 6370), view, id -> 4, true, true);
		check("gambler-from-plus4", want(w, 955) == 1L, "+4 gambler weapon wants one more scroll, got " + want(w, 955));
		w = org.l2jmobius.gameserver.livingpop.Enchanting.wantedScrolls(gear(org.l2jmobius.gameserver.livingpop.LivingGear.Slot.WEAPON, 6370), view, id -> 5, true, true);
		check("at-target-empty", w.isEmpty(), "a weapon at its target wants nothing");

		// 5. a full-body armor: its safe level is +4
		w = org.l2jmobius.gameserver.livingpop.Enchanting.wantedScrolls(gear(org.l2jmobius.gameserver.livingpop.LivingGear.Slot.CHEST, 433), view, atZero, false, false);
		check("fullbody-safe4", want(w, 956) == 4L, "full-body chest +0 wants 4 armor scrolls, got " + want(w, 956));

		// 6. pieces at the safe level want nothing (the old buy bought none there either)
		w = org.l2jmobius.gameserver.livingpop.Enchanting.wantedScrolls(gear(org.l2jmobius.gameserver.livingpop.LivingGear.Slot.WEAPON, 6370, org.l2jmobius.gameserver.livingpop.LivingGear.Slot.CHEST, 352), view, atThree, false, false);
		check("safe-already-empty", w.isEmpty(), "everything at +3 wants nothing");

		if (_failures > 0)
		{
			System.out.println("EnchantScrollBuyTest: " + _failures + " FAILURES");
			System.exit(1);
		}
		System.out.println("EnchantScrollBuyTest: OK");
	}
}
