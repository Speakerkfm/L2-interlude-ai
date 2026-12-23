import org.l2jmobius.gameserver.livingpop.StatusArchetype;
import org.l2jmobius.gameserver.livingpop.StatusDream;
import org.l2jmobius.gameserver.livingpop.StatusDream.Dream;

/**
 * Standalone (no JUnit, no game server) regression harness for {@link StatusDream}
 * (BOT-2026-074): every lane names its nearest milestone, the milestones roll forward
 * as the state moves, and a fulfillment is only ever the same lane climbing.
 *
 * <p>Run from the project root ("L2J_Mobius_CT_0_Interlude github"):
 * <pre>
 *   javac -d build/test-classes -cp "dist/libs/*" \
 *         "java/org/l2jmobius/gameserver/livingpop/StatusDream.java" \
 *         "tests/java/StatusDreamTest.java"
 *   java -cp "build/test-classes" StatusDreamTest
 * </pre>
 * Exit code is 0 when every check passes, 1 otherwise.
 */
public class StatusDreamTest
{
	private static int checks = 0;
	private static int failures = 0;

	private static void check(boolean condition, String label)
	{
		checks++;
		if (condition)
		{
			System.out.println("  ok: " + label);
		}
		else
		{
			failures++;
			System.out.println("  FAIL: " + label);
		}
	}

	public static void main(String[] args)
	{
		System.out.println("StatusDreamTest");

		// each lane names its own milestone
		final Dream tycoon = StatusDream.of(StatusArchetype.TYCOON, 3, 40, 0);
		check((tycoon.kind() == StatusDream.KIND_WEAPON) && (tycoon.target() == 4), "a tycoon with a +3 weapon dreams of +4");
		check(tycoon.text().equals("Take its weapon to +4"), "the dream names itself: " + tycoon.text());
		final Dream duelist = StatusDream.of(StatusArchetype.DUELIST, 0, 45, 0);
		check((duelist.kind() == StatusDream.KIND_OUTLEVEL) && (duelist.target() == 45), "a duelist dreams of out-leveling its rival at 45");
		final Dream warlordPlain = StatusDream.of(StatusArchetype.WARLORD, 0, 40, 0);
		check((warlordPlain.kind() == StatusDream.KIND_CLAN) && (warlordPlain.target() == 1) && warlordPlain.text().equals("Join a clan"), "a clanless warlord dreams of a clan");
		final Dream warlordClan = StatusDream.of(StatusArchetype.WARLORD, 0, 40, 2);
		check((warlordClan.kind() == StatusDream.KIND_CLAN) && (warlordClan.target() == 3), "a warlord of a level-2 clan dreams of level 3");

		// the milestones roll with the state: passing one names the next, never a hang
		check(StatusDream.of(StatusArchetype.TYCOON, 4, 40, 0).target() == 5, "the +4 taken, the tycoon dreams of +5");
		check(StatusDream.of(StatusArchetype.DUELIST, 0, 47, 0).target() == 47, "the rival climbed to 47, the duelist follows");

		// fulfillment: the same lane climbing, never a reroll across lanes
		check(StatusDream.fulfilled(tycoon, StatusDream.of(StatusArchetype.TYCOON, 4, 40, 0)), "the weapon step rising is the dream fulfilled");
		check(!StatusDream.fulfilled(tycoon, tycoon), "the same dream again is not a fulfillment");
		check(!StatusDream.fulfilled(duelist, StatusDream.of(StatusArchetype.DUELIST, 0, 44, 0)), "a lower rival is a pass, not a fulfillment");
		check(!StatusDream.fulfilled(tycoon, duelist), "a lane change is a reroll, not a fulfillment");
		check(!StatusDream.fulfilled(null, tycoon) && !StatusDream.fulfilled(tycoon, null), "a missing side is never a fulfillment");

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}
}
