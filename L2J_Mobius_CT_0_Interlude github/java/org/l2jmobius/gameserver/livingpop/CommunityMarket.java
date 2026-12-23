package org.l2jmobius.gameserver.livingpop;

import java.util.HashMap;
import java.util.Map;

import org.l2jmobius.gameserver.data.xml.MultisellData;
import org.l2jmobius.gameserver.model.multisell.Entry;
import org.l2jmobius.gameserver.model.multisell.Ingredient;
import org.l2jmobius.gameserver.model.multisell.ListContainer;

/**
 * The community-board market as the clans' treasury sees it (BOT-2026-058): the adena price of what a multisell
 * sells. The level-up items (Blood Mark and the later ones) are sold by no NPC shop, but the board's market
 * lists them, so a clan's treasury can buy one there exactly as a player does. Prices are read once from the
 * server's own multisell data and kept: a multisell changes only with a restart, like any shop's.
 */
final class CommunityMarket
{
	private static volatile Map<Integer, Long> _prices;

	private CommunityMarket()
	{
	}

	/**
	 * @param itemId the item
	 * @return the cheapest adena price the market asks for one of it, 0 when no multisell sells it
	 */
	static long price(int itemId)
	{
		Map<Integer, Long> prices = _prices;
		if (prices == null)
		{
			prices = new HashMap<>();
			for (ListContainer list : MultisellData.getInstance().getLists())
			{
				for (Entry entry : list.getEntries())
				{
					if ((entry.getProducts().size() == 1) && (entry.getIngredients().size() == 1))
					{
						final Ingredient product = entry.getProducts().get(0);
						final Ingredient ingredient = entry.getIngredients().get(0);
						if ((product.getItemId() > 0) && (ingredient.getItemId() == 57) && (ingredient.getItemCount() > 0))
						{
							prices.merge(product.getItemId(), (long) ingredient.getItemCount(), Math::min);
						}
					}
				}
			}
			_prices = prices; // a racing build makes the same map: harmless, like LivingClanWarehouse's second copy
		}
		return _prices.getOrDefault(itemId, 0L);
	}
}
