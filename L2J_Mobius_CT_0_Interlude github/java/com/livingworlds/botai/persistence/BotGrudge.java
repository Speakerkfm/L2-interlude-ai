package com.livingworlds.botai.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * One open or settled grudge row (Wi 2.1, §6.2). {@code decayAtMs} = 0 means
 * "never decays on its own"; the grudge layer (Wi 2.3) interprets severity.
 */
public record BotGrudge(long id, int victimId, int killerId, boolean killerIsPc, String spot, int severity, long decayAtMs, boolean settled)
{
	/** True when the decay deadline has passed (checked by the reader, not SQL, so tests fix time). */
	public boolean expired(Instant now)
	{
		return (decayAtMs > 0) && (decayAtMs <= now.toEpochMilli());
	}

	/**
	 * bot_grudge persistence (Wi 2.1). Game-free, Supplier&lt;Connection&gt;.
	 */
}
