package com.livingworlds.botai.kernel;

import static com.livingworlds.botai.kernel.BotAiBootstrap.*;

/**
 * Wi 2.9b stand keep-warm: revived-in-town bots cool to rows and the
 * one-shot measure list never re-hots them — the roster bled 462→387 over
 * 80 min. Re-hot cooled healthy rows so the population stays materialized.
 * Dev stand only (ini-gated, default off).
 */
/** Wi 4.10: async pass — poll the healer core for stuck bots, queue fixes. */
final class GeoHealerPass implements Runnable
{
	static final GeoHealerPass INSTANCE = new GeoHealerPass();

	@Override
	public void run()
	{
		try
		{
			if (_geoHealer == null)
			{
				return;
			}
			final long now = System.currentTimeMillis();
			for (Integer id : _geoAdapters.keySet())
			{
				final com.livingworlds.botai.director.GeoAction a = _geoHealer.pollAction(id, now);
				if (a != com.livingworlds.botai.director.GeoAction.NOOP)
				{
					_geoFixQueue.add(new long[]
					{
						id.longValue(), a.ordinal()
					});
					_geoSeen++;
				}
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi geo: healer pass failed: " + t);
		}
	}
}
