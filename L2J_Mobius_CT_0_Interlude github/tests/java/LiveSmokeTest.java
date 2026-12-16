import java.sql.DriverManager;
import java.util.concurrent.TimeUnit;

import com.livingworlds.botai.llm.LlmGateway;
import com.livingworlds.botai.llm.LlmReply;
import com.livingworlds.botai.llm.LlmRequest;
import com.livingworlds.botai.persistence.LlmCallDao;

/**
 * Wi 3.1 AC3: one real call to the provider with the §7.3 prompt shape.
 * Requires BOTAI_LLM_API_KEY in the environment; run via verify-llm.sh.
 */
public class LiveSmokeTest
{
	public static void main(String[] args) throws Exception
	{
		final String key = System.getenv("BOTAI_LLM_API_KEY");
		if (key == null || key.isBlank())
		{
			System.out.println("SKIP no key");
			return;
		}
		final var db = DriverManager.getConnection("jdbc:mysql://localhost/l2jmobiusinterlude_dev", "root", "");
		final LlmGateway gw = new LlmGateway("https://open.bigmodel.cn/api/paas/v4", "glm-4.5-flash", key, new LlmCallDao(() -> db), 1_800_000L, 16, 200_000L, 2);
		final String system = "Ты — лидер клана на сервере Lineage 2 Interlude. Ты управляешь политикой клана: войны, мир, альянсы, казна. Верни ТОЛЬКО JSON вида {\"action\": \"...\", \"params\": {...}, \"confidence\": 0..1, \"rationale\": \"...\"}. action — строго из LEGAL_ACTIONS. rationale — не длиннее двух предложений, по-русски.";
		final String persona = "{имя: VORTEX_LEAD, класс: Doomcryer, уровень: 76; черты: агрессия 0.7, дисциплина 0.6, амбиция 0.8}";
		final String brief = "{power_self: 42, power_neighbors: {RAVENS: 55, IRON: 30}, treasury: 12_000_000, active_wars: [], top3_grudges: [{clan: RAVENS, severity: 7}], hot_spots: [VoS], LEGAL_ACTIONS: [war_declare, peace_offer, alliance_offer, revenge_focus, spot_claim, budget_alloc, hold]}";
		final long t0 = System.currentTimeMillis();
		final LlmReply r = gw.ask(new LlmRequest("WAR_REVIEW", system, persona, brief, 200)).get(120, TimeUnit.SECONDS);
		final long ms = System.currentTimeMillis() - t0;
		System.out.println("latency_ms=" + ms + " tokens=" + r.tokensPrompt() + "+" + r.tokensCompletion() + " degraded=" + r.degraded());
		System.out.println("content=" + r.content());
		final boolean actionOk = r.content().contains("\"action\"");
		final boolean legal = r.content().contains("hold") || r.content().contains("war_declare") || r.content().contains("revenge_focus") || r.content().contains("peace_offer") || r.content().contains("alliance_offer") || r.content().contains("spot_claim") || r.content().contains("budget_alloc");
		System.out.println(actionOk && legal && !r.degraded() && ms < 120_000 ? "== LiveSmoke OK ==" : "== LiveSmoke FAIL ==");
		System.exit(actionOk && legal && !r.degraded() ? 0 : 1);
	}
}
