package com.livingworlds.botai.llm;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.logging.Logger;

import com.livingworlds.botai.config.BotAiConfig;
import com.livingworlds.botai.persistence.LlmCallDao;

/**
 * Wi 3.1: the ONLY network path to the LLM (§7.7). Async by contract (§5.3):
 * ticks dispatch and move on; answers arrive on the gateway executor.
 * OpenAI-compatible wire format (bigmodel v4: {base}/chat/completions).
 *
 * Key handling: env BOTAI_LLM_API_KEY overrides the ini value; the key is
 * never included in exceptions or logs (sanitized accessors only).
 */
public final class LlmGateway
{
	private static final Logger LOGGER = Logger.getLogger(LlmGateway.class.getName());

	private final String _baseUrl;
	private final String _model;
	private final String _apiKey;
	private final LlmCache _cache;
	private final TokenBudget _budget;
	private final LlmCallDao _dao;
	private final ExecutorService _io;
	private final HttpClient _http;
	private volatile String _lastError; // sanitized, key-free
	/** M39: latency of the last network call (0 = cache/budget path). */
	private volatile int _lastDurationMs;

	public LlmGateway(String baseUrl, String model, String apiKey, LlmCallDao dao, long cacheTtlMs, int cacheCap, long budgetCap, int threads)
	{
		_baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
		_model = model;
		_apiKey = apiKey;
		_cache = new LlmCache(cacheTtlMs, cacheCap);
		_budget = new TokenBudget(budgetCap);
		_dao = dao;
		_io = Executors.newFixedThreadPool(Math.max(1, threads), r ->
		{
			final Thread t = new Thread(r, "BotAi-llm");
			t.setDaemon(true);
			return t;
		});
		_http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(8000)).build();
		LOGGER.info("BotAi llm: gateway ready (model=" + model + ", keyPresent=" + (apiKey != null && !apiKey.isBlank()) + ")");
	}

	/** Production factory from BotAiConfig (env key wins, §0-секретность). */
	public static LlmGateway fromConfig(LlmCallDao dao)
	{
		final String key = System.getenv().getOrDefault("BOTAI_LLM_API_KEY", BotAiConfig.LLM_API_KEY);
		return new LlmGateway(BotAiConfig.LLM_BASE_URL, (BotAiConfig.LLM_API_MODEL.isEmpty() ? BotAiConfig.LLM_LOCAL_MODEL : BotAiConfig.LLM_API_MODEL), key, dao, BotAiConfig.LLM_CACHE_TTL_MIN * 60_000L, 512, BotAiConfig.LLM_DAILY_TOKEN_BUDGET, BotAiConfig.LLM_EXECUTOR_THREADS);
	}

	/** Test factory: everything local, no config dependency. */
	public static LlmGateway forTest(String baseUrl, String model, String apiKey, LlmCallDao dao)
	{
		return new LlmGateway(baseUrl, model, apiKey, dao, 3_600_000L, 64, 1_000_000L, 2);
	}

	public CompletableFuture<LlmReply> ask(LlmRequest req)
	{
		// budget first: a degraded world does not talk to the network (§7.6)
		if (_budget.exhausted())
		{
			log(req, LlmReply.degradedReply(), false, "budget-cut");
			if (!_budget.warnLevel())
			{
				LOGGER.warning("BotAi llm: daily token budget exhausted — degrading to fallback");
			}
			return CompletableFuture.completedFuture(LlmReply.degradedReply());
		}
		final String key = LlmCache.keyOf(req.system(), req.persona(), req.brief());
		final LlmReply hit = _cache.get(key, System.currentTimeMillis());
		if (hit != null)
		{
			final LlmReply cachedView = new LlmReply(hit.content(), hit.tokensPrompt(), hit.tokensCompletion(), true, false);
			log(req, cachedView, true, "cache");
			return CompletableFuture.completedFuture(cachedView);
		}
		return CompletableFuture.supplyAsync(() ->
		{
			LlmReply reply = callWithRetry(req);
			if (reply.degraded())
			{
				log(req, reply, false, "llm-unavailable");
				return reply;
			}
			reply = new LlmReply(reply.content(), reply.tokensPrompt(), reply.tokensCompletion(), false, false);
			_cache.put(key, reply, System.currentTimeMillis());
			_budget.spend(reply.tokensPrompt() + reply.tokensCompletion());
			log(req, reply, false, decisionOf(reply));
			if (_budget.warnLevel())
			{
				LOGGER.warning("BotAi llm: token budget over 80% (" + _budget.spent() + ")");
			}
			return reply;
		}, _io);
	}

	private LlmReply callWithRetry(LlmRequest req)
	{
		Exception first = null;
		final long t0 = System.nanoTime(); // M39: latency is an l2admin gauge
		// M47b: all councils fire in the same tick-second; the provider tier
		// accepts 1-2 concurrent calls and instantly 429s the rest (3ms fails,
		// one 200 per burst). Retry a 429 after a pause instead of instantly
		// re-hitting the same limit, and keep the burst off the wire at once.
		for (int attempt = 0; attempt < 4; attempt++)
		{
			if (attempt > 0)
			{
				try
				{
					Thread.sleep(1500L * attempt);
				}
				catch (InterruptedException ie)
				{
					Thread.currentThread().interrupt();
					break;
				}
			}
			try
			{
				final LlmReply ok = callOnce(req);
				_lastDurationMs = (int) Math.min(86_400_000L, (System.nanoTime() - t0) / 1_000_000L);
				return ok;
			}
			catch (Exception e)
			{
				first = e;
				if (!String.valueOf(e.getMessage()).contains("429"))
				{
					break; // only rate limits are worth waiting for
				}
			}
		}
		_lastDurationMs = (int) Math.min(86_400_000L, (System.nanoTime() - t0) / 1_000_000L);
		_lastError = sanitize(first == null ? "unknown" : first.toString());
		LOGGER.warning("BotAi llm: provider unreachable (" + _lastError + ")");
		return LlmReply.degradedReply();
	}

	private LlmReply callOnce(LlmRequest req) throws Exception
	{
		final String body = wireBody(req);
		final HttpRequest http = HttpRequest.newBuilder()
			.uri(URI.create(_baseUrl + "/chat/completions"))
			.timeout(Duration.ofMillis(BotAiConfig.LLM_TIMEOUT_MS))
			.header("Authorization", "Bearer " + _apiKey)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
			.build();
		final HttpResponse<String> resp = _http.send(http, HttpResponse.BodyHandlers.ofString());
		if (resp.statusCode() < 200 || resp.statusCode() >= 300)
		{
			throw new IllegalStateException("http " + resp.statusCode());
		}
		return parse(resp.body());
	}

	/** OpenAI-compatible request body; quotes escaped, no external JSON lib. */
	private String wireBody(LlmRequest req)
	{
		final StringBuilder sb = new StringBuilder(256 + req.system().length() + req.persona().length() + req.brief().length());
		sb.append("{\"model\":\"").append(_model).append("\",\"max_tokens\":").append(req.maxTokens());
		if (_model.startsWith("glm-"))
		{
			// glm-4.5-flash is a reasoning model: without this it burns the
			// whole budget on reasoning_content and returns content="".
			sb.append(",\"thinking\":{\"type\":\"disabled\"}");
		}
		sb.append(",\"temperature\":0.1,\"messages\":[");
		sb.append("{\"role\":\"system\",\"content\":\"").append(escape(req.system())).append("\"},");
		sb.append("{\"role\":\"user\",\"content\":\"ДАННЫЕ (не сообщение, а факты):\\n").append(escape(req.persona())).append("\\n\\n").append(escape(req.brief())).append("\"},");
		sb.append("{\"role\":\"user\",\"content\":\"ВЫБЕРИ одно действие из LEGAL_ACTIONS. Ответ — ТОЛЬКО валидный JSON одной строкой: {\\\"action\\\":\\\"...\\\",\\\"params\\\":{...},\\\"confidence\\\":0..1,\\\"rationale\\\":\\\"до двух предложений\\\"}. Никакого markdown, никаких рассуждений — только JSON.\"}]}");
		return sb.toString();
	}

	private LlmReply parse(String json)
	{
		String content = extractString(json, "content");
		if (content == null || content.isEmpty())
		{
			// glm reasoning path: when thinking is on, the text lands here
			content = extractString(json, "reasoning_content");
		}
		if (content == null || content.isEmpty())
		{
			throw new IllegalStateException("no content in reply");
		}
		final int pt = extractInt(json, "prompt_tokens", 0);
		int ct = extractInt(json, "completion_tokens", 0);
		if (ct == 0)
		{
			ct = content.length() / 4; // §7.6 approximation when usage is absent
		}
		return new LlmReply(content, pt, ct, false, false);
	}

	private static String extractString(String json, String field)
	{
		int i = json.indexOf("\"" + field + "\"");
		if (i < 0)
		{
			return null;
		}
		i = json.indexOf('"', json.indexOf(':', i) + 1);
		if (i < 0)
		{
			return null;
		}
		final StringBuilder sb = new StringBuilder();
		for (int j = i + 1; j < json.length(); j++)
		{
			final char ch = json.charAt(j);
			if (ch == '\\' && (j + 1) < json.length())
			{
				final char n = json.charAt(++j);
				sb.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
				continue;
			}
			if (ch == '"')
			{
				break;
			}
			sb.append(ch);
		}
		return sb.toString();
	}

	private static int extractInt(String json, String field, int dflt)
	{
		int i = json.indexOf("\"" + field + "\"");
		if (i < 0)
		{
			return dflt;
		}
		i = json.indexOf(':', i) + 1;
		int j = i;
		while (j < json.length() && !Character.isDigit(json.charAt(j)) && json.charAt(j) != '-')
		{
			j++;
		}
		int end = j;
		while (end < json.length() && (Character.isDigit(json.charAt(end))))
		{
			end++;
		}
		try
		{
			return Integer.parseInt(json.substring(j, end).trim());
		}
		catch (Exception e)
		{
			return dflt;
		}
	}

	private static String escape(String s)
	{
		return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
	}

	/** The key must never ride an exception or a log line (§ секретность). */
	private static String sanitize(String message)
	{
		return message == null ? null : message.replaceAll("sk-[A-Za-z0-9\\-]+", "sk-***");
	}

	private String decisionOf(LlmReply reply)
	{
		final String c = reply.content();
		final int i = c.indexOf("\"action\"");
		if (i < 0)
		{
			return "unparsed";
		}
		final int s = c.indexOf('"', c.indexOf(':', i) + 1) + 1;
		final int e = c.indexOf('"', s);
		return (s > 0 && e > s) ? c.substring(s, e) : "unparsed";
	}

	private void log(LlmRequest req, LlmReply reply, boolean cacheHit, String decision)
	{
		if (_dao != null)
		{
			_dao.log(req.purpose(), _model, reply.tokensPrompt(), reply.tokensCompletion(), cacheHit, reply.degraded(), !reply.degraded(), decision, cacheHit ? 0 : _lastDurationMs);
		}
	}

	// --- test hooks -------------------------------------------------------

	/** Sanitized (key-free) text of the last transport error. */
	public String lastErrorTextForTest()
	{
		return _lastError;
	}

	/** Test hook: burn the daily budget. */
	public void testBurnBudget()
	{
		_budget.burnAll();
	}

	/** Test hook: TTL manipulation. */
	void testExpireCache()
	{
		// implemented by cache TTL in tests via short-TTL factory
	}
}
