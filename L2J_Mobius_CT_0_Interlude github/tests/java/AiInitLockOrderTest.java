import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import org.l2jmobius.gameserver.ai.CreatureAI;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.templates.CreatureTemplate;

/**
 * Standalone (no JUnit, no game server) regression harness for {@link Creature#getAI()}'s lazy
 * init, the lock whose monitor discipline decided BOT-2026-070.
 *
 * <p>The incident (DeadlockWatcher 2026-12-23 22:46): two threads each inside
 * {@code Monster.onTeleported} (holding their master's monitor) both reached
 * {@code MinionList.onMasterTeleported -> decayMe -> World.removeVisibleObject -> getAI} of the
 * OTHER thread's master. With the lazy init synchronizing on the instance, each thread grabbed
 * for the other's held monitor: a permanent AB-BA that froze the cold simulation for 45 minutes.
 *
 * <p>This harness reproduces the crossing deterministically: both threads enter their
 * synchronized block first (a barrier INSIDE both blocks guarantees the monitors are held),
 * then each calls getAI on the other's creature. If the lazy init ever takes the instance
 * monitor the two threads deadlock forever and the latch below times out.
 *
 * <p>Run from the project root ("L2J_Mobius_CT_0_Interlude github"):
 * <pre>
 *   javac -d build/test-classes -sourcepath java \
 *         "java/org/l2jmobius/gameserver/model/actor/Creature.java" \
 *         "tests/java/AiInitLockOrderTest.java"
 *   java -cp build/test-classes AiInitLockOrderTest
 * </pre>
 * Exit code is 0 when every check passes, 1 otherwise.
 */
public class AiInitLockOrderTest
{
	private static int checks = 0;
	private static int failures = 0;

	static final class StubCreature extends Creature
	{
		StubCreature(int objectId, CreatureTemplate template)
		{
			super(objectId, template);
		}

		@Override
		protected CreatureAI initAI()
		{
			return new CreatureAI(this);
		}

		@Override
		public void updateAbnormalEffect()
		{
		}

		@Override
		public org.l2jmobius.gameserver.model.item.instance.Item getActiveWeaponInstance()
		{
			return null;
		}

		@Override
		public org.l2jmobius.gameserver.model.item.Weapon getActiveWeaponItem()
		{
			return null;
		}

		@Override
		public org.l2jmobius.gameserver.model.item.instance.Item getSecondaryWeaponInstance()
		{
			return null;
		}

		@Override
		public org.l2jmobius.gameserver.model.item.ItemTemplate getSecondaryWeaponItem()
		{
			return null;
		}

		@Override
		public void sendInfo(org.l2jmobius.gameserver.model.actor.Player player)
		{
		}

		@Override
		public boolean isAutoAttackable(Creature attacker)
		{
			return false;
		}

		@Override
		public int getLevel()
		{
			return 1;
		}
	}

	private static void truth(boolean condition, String label)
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

	public static void main(String[] args) throws Exception
	{
		final CreatureTemplate template = new CreatureTemplate(new StatSet());
		final Creature a = new StubCreature(1, template);
		final Creature b = new StubCreature(2, template);

		// The AB-BA crossing: each thread holds its own creature's monitor and asks for the
		// other's AI while the second thread holds that monitor and asks back.
		final CyclicBarrier bothHolding = new CyclicBarrier(2);
		final CountDownLatch crossed = new CountDownLatch(2);
		final Runnable grabA = new Runnable()
		{
			@Override
			public void run()
			{
				synchronized (a)
				{
					awaitBothHolding(bothHolding);
					b.getAI(); // BOT-2026-070: must not block on b's instance monitor
					crossed.countDown();
				}
			}
		};
		final Runnable grabB = new Runnable()
		{
			@Override
			public void run()
			{
				synchronized (b)
				{
					awaitBothHolding(bothHolding);
					a.getAI(); // BOT-2026-070: must not block on a's instance monitor
					crossed.countDown();
				}
			}
		};
		final Thread t1 = new Thread(grabA, "ai-lock-a");
		final Thread t2 = new Thread(grabB, "ai-lock-b");
		t1.setDaemon(true);
		t2.setDaemon(true);
		t1.start();
		t2.start();

		System.out.println("AiInitLockOrderTest");
		final boolean finished = crossed.await(5, TimeUnit.SECONDS);
		truth(finished, "cross-grab getAI completes while both instance monitors are held (no AB-BA)");
		if (!finished)
		{
			t1.interrupt();
			t2.interrupt();
		}

		// The init still happens exactly once per creature and is stable afterwards.
		truth(a.getAI() == a.getAI(), "getAI is stable after init (a)");
		truth(b.getAI() == b.getAI(), "getAI is stable after init (b)");
		truth(a.getAI() != b.getAI(), "two creatures never share one AI");

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void awaitBothHolding(CyclicBarrier bothHolding)
	{
		try
		{
			bothHolding.await(5, TimeUnit.SECONDS); // both instance monitors are held past this point
		}
		catch (Exception ignored)
		{
		}
	}
}
