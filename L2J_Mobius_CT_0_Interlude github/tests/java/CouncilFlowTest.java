import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.livingworlds.botai.llm.LlmGateway;
import com.livingworlds.botai.mind.CouncilDecision;
import com.livingworlds.botai.persistence.CouncilDecisionDao;
import com.livingworlds.botai.social.ClanBrief;
import com.livingworlds.botai.social.ClanCouncil;
import com.livingworlds.botai.social.CouncilLedger;

/**
 * Wi 3.3 AC2: the full pipeline against a fake provider — ask → parse →
 * guardrails → audit rows with verdicts.
 */
public class CouncilFlowTest
{
	static int fails = 0;

	static void check(boolean ok, String what)
	{
		if (ok)
		{
			System.out.println("PASS " + what);
		}
		else
		{
			fails++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		final AtomicInteger mode = new AtomicInteger(0); // 0 = good json, 1 = garbage
		final HttpServer server = HttpServer.create(new InetSocketAddress(18902), 0);
		server.createContext("/v4/chat/completions", new HttpHandler()
		{
			@Override
			public void handle(HttpExchange ex) throws IOException
			{
				final String content = mode.get() == 0
					? "{\\\"action\\\":\\\"revenge_focus\\\",\\\"params\\\":{\\\"target\\\":\\\"RAVENS\\\"},\\\"confidence\\\":0.8,\\\"rationale\\\":\\\"обида велика\\\"}"
					: "какой-то текст без json";
				final String resp = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\"}}],\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":40}}";
				final byte[] b = resp.getBytes(StandardCharsets.UTF_8);
				ex.sendResponseHeaders(200, b.length);
				try (OutputStream os = ex.getResponseBody())
				{
					os.write(b);
				}
			}
		});
		server.start();
		try
		{
			final var db = DriverManager.getConnection("jdbc:mysql://localhost/l2jmobiusinterlude_dev", "root", "");
			final int clanId = 9950 + (int) (System.currentTimeMillis() % 500);
			final LlmGateway gw = new LlmGateway("http://127.0.0.1:18902/v4", "test-model", "sk-X", new LlmCallDaoStub(), 3_600_000L, 16, 1_000_000L, 2);
			final CouncilDecisionDao audit = new CouncilDecisionDao(() -> newConnection());
			final ClanCouncil council = new ClanCouncil(gw, audit, new CouncilLedger(System::currentTimeMillis), 200);
			final var self = new ClanBrief.ClanFacts(clanId, "VORTEX", 52, 5_000_000L, Set.of(), Map.of(20, 7), List.of());
			final var all = List.of(self, new ClanBrief.ClanFacts(20, "RAVENS", 55, 30_000_000L, Set.of(), Map.of(), List.of()));

			// good reply -> APPLIED revenge_focus
			final CompletableFuture<CouncilDecision> f1 = council.advise(clanId, "WAR_REVIEW", self, all, 20, 4, 20, "{имя: LEAD}");
			final CouncilDecision d1 = f1.get(30, TimeUnit.SECONDS);
			check(d1 != null && "revenge_focus".equals(d1.action()) && "RAVENS".equals(d1.target()), "AC2 pipeline applied revenge_focus");
			// immediate second call: point cooldown -> null (no call)
			check(council.advise(clanId, "WAR_REVIEW", self, all, 20, 4, 20, "{имя: LEAD}").get(5, TimeUnit.SECONDS) == null, "AC2 point cooldown honored");

			// garbage reply -> FALLBACK (deterministic hold on weak grudge)
			final int otherClan = clanId + 1;
			mode.set(1);
			final CouncilDecision d2 = council.advise(otherClan, "WAR_REVIEW", self, all, 20, 4, 20, "{имя: LEAD}").get(30, TimeUnit.SECONDS);
			check(d2 != null && "hold".equals(d2.action()), "AC2 garbage -> fallback hold");

			// audit rows: one APPLIED + one FALLBACK for this run
			try (var c = newConnection(); var st = c.createStatement())
			{
				final var rs = st.executeQuery("SELECT verdict, action FROM council_decision WHERE clan_id IN (" + clanId + "," + otherClan + ") ORDER BY id");
				int applied = 0;
				int fallback = 0;
				while (rs.next())
				{
					applied += "APPLIED".equals(rs.getString(1)) ? 1 : 0;
					fallback += "FALLBACK".equals(rs.getString(1)) ? 1 : 0;
				}
				check(applied >= 1 && fallback >= 1, "AC2 audit rows applied=" + applied + " fallback=" + fallback);
				st.executeUpdate("DELETE FROM council_decision WHERE clan_id IN (" + clanId + "," + otherClan + ")");
			}
			System.out.println(fails == 0 ? "== CouncilFlowTest OK ==" : "== CouncilFlowTest FAILURES: " + fails + " ==");
			System.exit(fails == 0 ? 0 : 1);
		}
		finally
		{
			server.stop(0);
		}
	}

	static java.sql.Connection newConnection()
	{
		try
		{
			return DriverManager.getConnection("jdbc:mysql://localhost/l2jmobiusinterlude_dev", "root", "");
		}
		catch (Exception e)
		{
			throw new RuntimeException(e);
		}
	}

	static class LlmCallDaoStub extends com.livingworlds.botai.persistence.LlmCallDao
	{
		LlmCallDaoStub()
		{
			super(() -> null);
		}

		@Override
		public void log(String purpose, String model, int tokensPrompt, int tokensCompletion, boolean cacheHit, boolean degraded, boolean ok, String decision)
		{
			// no-op: this test exercises the council audit, not the call log
		}
	}
}
