const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, Authorization",
  "Access-Control-Max-Age": "86400"
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", ...cors }
  });
}

function validHttpsUrl(value) {
  try {
    const u = new URL(value);
    return u.protocol === "https:" && !!u.hostname && !u.username && !u.password;
  } catch { return false; }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") return new Response(null, { headers: cors });

    if (url.pathname === "/" || url.pathname === "/health") {
      return json({
        ok: true,
        service: env.APP_NAME || "APK Преводач BG",
        version: env.API_VERSION || "2",
        status: "worker_online",
        dispatch_configured: !!(env.GITHUB_TOKEN && env.GITHUB_REPOSITORY),
        translation_configured: !!env.TRANSLATE_URL,
        storage: "no-r2"
      });
    }

    if (url.pathname === "/api/jobs" && request.method === "POST") {
      if (!env.APP_API_KEY || request.headers.get("Authorization") !== `Bearer ${env.APP_API_KEY}`) {
        return json({ error: "unauthorized", message: "Липсва или е невалиден API ключ." }, 401);
      }
      if (!env.GITHUB_TOKEN || !env.GITHUB_REPOSITORY || !env.TRANSLATE_URL) {
        return json({
          error: "processor_not_configured",
          message: "Необходимо е да се добавят Worker secrets: GITHUB_TOKEN, GITHUB_REPOSITORY и TRANSLATE_URL."
        }, 503);
      }
      let body;
      try { body = await request.json(); } catch { return json({ error: "invalid_json" }, 400); }
      const apkUrl = body?.apk_url;
      const language = body?.target_language;
      if (!validHttpsUrl(apkUrl)) return json({ error: "invalid_apk_url", message: "Нужен е директен HTTPS линк към APK файла." }, 400);
      if (!["bg", "en", "el", "ru", "uk", "vi", "zh", "it", "es"].includes(language)) return json({ error: "invalid_language", supported: ["bg", "en", "el", "ru", "uk", "vi", "zh", "it", "es"] }, 400);

      const endpoint = `https://api.github.com/repos/${env.GITHUB_REPOSITORY}/actions/workflows/translate-rebuild-sign.yml/dispatches`;
      const response = await fetch(endpoint, {
        method: "POST",
        headers: {
          "Authorization": `Bearer ${env.GITHUB_TOKEN}`,
          "Accept": "application/vnd.github+json",
          "X-GitHub-Api-Version": "2022-11-28",
          "User-Agent": "APK-Prevodach-BG-Worker",
          "Content-Type": "application/json"
        },
        body: JSON.stringify({
          ref: env.GITHUB_BRANCH || "main",
          inputs: {
            apk_url: apkUrl,
            target_language: language,
            translate_url: env.TRANSLATE_URL
          }
        })
      });
      if (!response.ok) {
        const detail = (await response.text()).slice(0, 1000);
        return json({ error: "github_dispatch_failed", status: response.status, detail }, 502);
      }
      return json({
        ok: true,
        status: "queued",
        message: "Заявката е изпратена към GitHub Actions. Резултатът ще бъде наличен като artifact след успешно изпълнение."
      }, 202);
    }
    return json({ error: "not_found" }, 404);
  }
};
