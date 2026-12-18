package com.livingworlds.botai.kernel;

/**
 * A tickable bot, game-agnostic so the kernel is unit-testable without the
 * gameserver (main()-harness convention of tests/run_all.sh). The stand-only
 * adapter over a live Player is wired in BotAiBootstrap.
 */
public interface BotHandle
{
	/** Stable identity; defines the shard: shard = botId % shardCount. */
	long botId();

	/**
	 * LOD (§5.4): true when the bot is inside the attention radius of a live
	 * player or is in combat — tick periods are FULL, otherwise IDLE.
	 */
	boolean inAttention();

	/**
	 * One tick of this bot. Runs on the bot's shard thread; exceptions are
	 * caught by the kernel (per-bot isolation) and counted by the monitor.
	 * @param ctx layer, period and budget of this tick
	 */
	void tick(TickContext ctx) throws Exception;
}
