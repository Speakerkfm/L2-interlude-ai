package com.livingworlds.botai.social;

import org.l2jmobius.gameserver.handler.IVoicedCommandHandler;
import org.l2jmobius.gameserver.model.actor.Player;

/**
 * Wi 4.7 (§8.5): the player entry point into bot wars —
 * {@code .botmerc} joins the newest published contract; the payout arrives
 * from the clan chest when the contract settles. Lives in botai/** so the
 * surgical invariant holds; registered from BotAiBootstrap.init().
 */
public class MercCommand implements IVoicedCommandHandler
{
	private final MercService _service;

	public MercCommand(MercService service)
	{
		_service = service;
	}

	@Override
	public boolean onCommand(String command, Player player, String params)
	{
		final long now = System.currentTimeMillis();
		final MercService.Contract c = _service.newest(now);
		if (c == null)
		{
			player.sendMessage("[Наёмники] Открытых контрактов нет.");
			return true;
		}
		if (!_service.join(c, player.getObjectId(), now))
		{
			player.sendMessage("[Наёмники] Лимит контрактов на сегодня исчерпан.");
			return true;
		}
		player.sendMessage("[Наёмники] Контракт #" + c.id + ": клан " + c.clanName + " платит " + c.reward + " адены. Участвуйте в боях клана до исхода.");
		return true;
	}

	@Override
	public String[] getCommandList()
	{
		return new String[]
		{
			"botmerc"
		};
	}
}
