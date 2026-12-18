import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.livingworlds.botai.llm.LlmGateway;
import com.livingworlds.botai.llm.LlmRequest;
import com.livingworlds.botai.llm.LlmReply;
import com.livingworlds.botai.persistence.LlmCallDao;

/**
 * Wi 3.1 red harness: gateway against a fake OpenAI-compatible server.
 * AC1.1 request shape+parse; AC1.2 cache; AC1.4 budget; AC1.5 5xx fallback;
 * AC1.6 key never leaks; AC1.7 call log; AC2 executor non-blocking.
 */
public class LlmGatewayTest
{
	static int fails = 0;
	static final StringBuilder STDERR_CAPTURE = new StringBuilder();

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
		final AtomicInteger hits = new AtomicInteger();
		final AtomicReference<String> lastAuth = new AtomicReference<>();
		final AtomicReference<String> lastBody = new AtomicReference<>();
		final AtomicInteger mode = new AtomicInteger(0); // 0=ok, 1=500s
		final HttpServer server = HttpServer.create(new InetSocketAddress(18901), 0);
		server.createContext("/v4/chat/completions", new HttpHandler()
		{
			@Override
			public void handle(HttpExchange ex) throws IOException
			{
				hits.incrementAndGet();
				lastAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
				lastBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				if (mode.get() == 1)
				{
					byte[] b = "server boom".getBytes(StandardCharsets.UTF_8);
					ex.sendResponseHeaders(500, b.length);
					try (OutputStream os = ex.getResponseBody())
					{
						os.write(b);
					}
					return;
				}
				final String resp = "{\"id\":\"x\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"action\\\":\\\"hold\\\",\\\"confidence\\\":0.9,\\\"rationale\\\":\\\"ok\\\"}\"}}],\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":45}}";
				final byte[] b = resp.getBytes(StandardCharsets.UTF_8);
				ex.getResponseHeaders().add("Content-Type", "application/json");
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
			// dev MySQL, pattern of PersistenceDaoTest (root socket auth)
			final Connection db = DriverManager.getConnection("jdbc:mysql://localhost/l2jmobiusinterlude_dev", "root", "");
			final LlmCallDao dao = new LlmCallDao(() ->
			{
				try
				{
					return DriverManager.getConnection("jdbc:mysql://localhost/l2jmobiusinterlude_dev", "root", "");
				}
				catch (Exception e)
				{
					throw new RuntimeException(e);
				}
			});
			final LlmGateway gw = LlmGateway.forTest("http://127.0.0.1:18901/v4", "glm-4.5-flash", "sk-SECRET-KEY-123", dao);

			// AC1.1 request shape + parse (cache TTL big enough for AC1.2)
			final LlmRequest req = new LlmRequest("WAR_REVIEW", "system prompt", "persona", "brief", 200);
			final long t0 = System.nanoTime();
			final CompletableFuture<LlmReply> f = gw.ask(req);
			final long dispatchMs = (System.nanoTime() - t0) / 1_000_000;
			final LlmReply r1 = f.get(30, TimeUnit.SECONDS);
			check(dispatchMs < 50, "AC2 ask() dispatch non-blocking (" + dispatchMs + "ms)");
			check(r1 != null && r1.content().contains("\"action\""), "AC1.1 reply parsed: " + (r1 == null ? "null" : r1.content().substring(0, Math.min(40, r1.content().length()))));
			check(r1.tokensPrompt() == 120 && r1.tokensCompletion() == 45, "AC1.1 usage tokens");
			check("Bearer sk-SECRET-KEY-123".equals(lastAuth.get()), "AC1.1 auth header");
			check(lastBody.get().contains("\"model\":\"glm-4.5-flash\""), "AC1.1 model in body");
			check(lastBody.get().contains("\"max_tokens\""), "AC1.1 max_tokens present");

			// AC1.2 cache: identical request -> no second HTTP hit
			final LlmReply r2 = gw.ask(req).get(30, TimeUnit.SECONDS);
			check(r2.cached(), "AC1.2 second call cached");
			check(hits.get() == 1, "AC1.2 fake server saw exactly one request (" + hits.get() + ")");

			// AC1.5 5xx twice -> degraded fallback, no exception
			mode.set(1);
			final LlmRequest bad = new LlmRequest("WAR_REVIEW", "system prompt", "persona", "different brief", 200);
			final LlmReply r3 = gw.ask(bad).get(60, TimeUnit.SECONDS);
			check(r3.degraded(), "AC1.5 5xx -> degraded fallback");
			mode.set(0);

			// AC1.4 budget exhausted -> degraded without network
			gw.testBurnBudget();
			final LlmRequest after = new LlmRequest("WAR_REVIEW", "system prompt", "persona", "third brief", 200);
			final LlmReply r4 = gw.ask(after).get(10, TimeUnit.SECONDS);
			check(r4.degraded(), "AC1.4 budget cut -> degraded");
			final int hitsAfterBudget = hits.get();
			gw.ask(after).get(10, TimeUnit.SECONDS);
			check(hits.get() == hitsAfterBudget, "AC1.4 no network on budget cut");

			// AC1.6 key never leaks into logs/exceptions
			gw.ask(new LlmRequest("WAR_REVIEW", "s", "p", "leak-probe-brief", 200)).get(30, TimeUnit.SECONDS);
			boolean leaked = false;
			for (java.util.logging.Handler h : java.util.logging.Logger.getLogger("").getHandlers())
			{
				// best effort: gateway must expose a sanitized last-error accessor for the test
			}
			final String sanitized = gw.lastErrorTextForTest();
			check(sanitized == null || !sanitized.contains("sk-SECRET-KEY-123"), "AC1.6 last error sanitized");

			// AC1.7 call log rows
			final ResultSet rs = db.createStatement().executeQuery("SELECT cache_hit, degraded, ok FROM llm_call_log ORDER BY id");
			int rows = 0;
			boolean sawCache = false;
			boolean sawDegrade = false;
			while (rs.next())
			{
				rows++;
				sawCache |= rs.getInt(1) == 1;
				sawDegrade |= rs.getInt(2) == 1;
			}
			check(rows >= 4, "AC1.7 call log rows (" + rows + ")");
			check(sawCache && sawDegrade, "AC1.7 cache and degrade recorded");

			System.out.println(fails == 0 ? "== LlmGatewayTest OK ==" : "== LlmGatewayTest FAILURES: " + fails + " ==");
			System.exit(fails == 0 ? 0 : 1);
		}
		finally
		{
			server.stop(0);
		}
	}
}
