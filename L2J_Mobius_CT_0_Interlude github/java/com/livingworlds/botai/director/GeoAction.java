package com.livingworlds.botai.director;

/** Действия целителя геодаты в порядке эскалации. */
public enum GeoAction
{
	NOOP,
	/** Пере-путь к ближайшей достижимой точке (первый страйк). */
	NUDGE,
	/** Перевыбор цели после снятия якорного бенчмарка по TTL. */
	RETRY_ANCHOR,
	/** Телепорт в валидную клетку рядом (только с geoHealerTeleport=True). */
	TELEPORT_SAFE,
	/** Выдать бота движку на cold-переход (безнадёжное застревание). */
	DEMOTE
}
