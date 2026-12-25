const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, Authorization",
  "Access-Control-Max-Age": "86400"
};
const LANGUAGES = ["bg", "en", "el", "ru", "uk", "vi", "zh", "it", "es"];
const TTL = 86400;
function json(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json; charset=utf-8", ...cors } });
}
function authorized(request, secret) {
  return !!secret && request.headers.get("Authorization") === `Bearer ${secret}`;
}
function jobKey(id, suffix) { return `job:${id}:${suffix}`; }
function validId(id) { return /^[a-f0-9]{32}$/.test(id || ""); }
async function saveJob(env, id, data) { await env.JOBS.put(jobKey(id, "meta"), JSON.stringify(data), { expirationTtl: TTL }); }
async function getJob(env, id) { const raw = await env.JOBS.get(jobKey(id, "meta")); return raw ? JSON.parse(raw) : null; }

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") return new Response(null, { headers: cors });
    if (url.pathname === "/" || url.pathname === "/health") {
      return json({ ok: true, service: env.APP_NAME || "APK Преводач BG", version: "3", status: "worker_online", storage: env.JOBS ? "private-kv" : "not-configured", dispatch_configured: !!(env.GITHUB_TOKEN && env.GITHUB_REPOSITORY), auth_configured: !!env.APP_API_KEY && !!env.JOB_SECRET });
    }
    if (!env.JOBS) return json({ error: "storage_not_configured", message: "Worker KV binding JOBS не е конфигуриран." }, 503);

    if (url.pathname === "/api/jobs" && request.method === "POST") {
      if (!authorized(request, env.APP_API_KEY)) return json({ error: "unauthorized" }, 401);
      if (!env.GITHUB_TOKEN || !env.GITHUB_REPOSITORY || !env.JOB_SECRET) return json({ error: "processor_not_configured" }, 503);
      let body;
      try { body = await request.json(); } catch { return json({ error: "invalid_json" }, 400); }
      const language = body?.target_language;
      const apk = body?.apk_base64;
      const filename = String(body?.filename || "input.apk").replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 100);
      if (!LANGUAGES.includes(language)) return json({ error: "invalid_language", supported: LANGUAGES }, 400);
      if (typeof apk !== "string" || apk.length < 8 || apk.length > 24 * 1024 * 1024) return json({ error: "apk_size_invalid", message: "APK трябва да е до около 18 MB за временното KV съхранение." }, 413);
      if (!apk.startsWith("UEs")) return json({ error: "invalid_apk", message: "Файлът не изглежда като APK/ZIP." }, 400);
      const id = crypto.randomUUID().replace(/-/g, "");
      await env.JOBS.put(jobKey(id, "input"), apk, { expirationTtl: TTL });
      await saveJob(env, id, { id, filename, language, status: "queued", created_at: new Date().toISOString() });
      const endpoint = `https://api.github.com/repos/${env.GITHUB_REPOSITORY}/actions/workflows/translate-rebuild-sign.yml/dispatches`;
      const response = await fetch(endpoint, {
        method: "POST",
        headers: { "Authorization": `Bearer ${env.GITHUB_TOKEN}`, "Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28", "User-Agent": "APK-Prevodach-BG-Worker", "Content-Type": "application/json" },
        body: JSON.stringify({ ref: env.GITHUB_BRANCH || "main", inputs: { job_id: id, target_language: language } })
      });
      if (!response.ok) {
        await env.JOBS.delete(jobKey(id, "input"));
        await saveJob(env, id, { id, status: "failed", error: "GitHub Actions не прие заявката." });
        return json({ error: "github_dispatch_failed", status: response.status }, 502);
      }
      return json({ ok: true, job_id: id, status: "queued" }, 202);
    }

    const statusMatch = url.pathname.match(/^\/api\/jobs\/([a-f0-9]{32})$/);
    if (statusMatch && request.method === "GET") {
      if (!authorized(request, env.APP_API_KEY)) return json({ error: "unauthorized" }, 401);
      const job = await getJob(env, statusMatch[1]);
      return job ? json(job) : json({ error: "job_not_found" }, 404);
    }
    const downloadMatch = url.pathname.match(/^\/api\/jobs\/([a-f0-9]{32})\/download$/);
    if (downloadMatch && request.method === "GET") {
      if (!authorized(request, env.APP_API_KEY)) return json({ error: "unauthorized" }, 401);
      const id = downloadMatch[1], job = await getJob(env, id);
      if (!job || job.status !== "completed") return json({ error: "result_not_ready" }, 409);
      const apk = await env.JOBS.get(jobKey(id, "output"));
      return apk ? json({ filename: job.output_filename || "translated.apk", apk_base64: apk }) : json({ error: "result_expired" }, 404);
    }

    const internal = url.pathname.match(/^\/api\/internal\/jobs\/([a-f0-9]{32})\/(input|result|status)$/);
    if (internal) {
      if (!authorized(request, env.JOB_SECRET)) return json({ error: "unauthorized" }, 401);
      const id = internal[1], action = internal[2];
      if (action === "input" && request.method === "GET") {
        const apk = await env.JOBS.get(jobKey(id, "input"));
        return apk ? new Response(apk, { headers: { "Content-Type": "text/plain", ...cors } }) : json({ error: "input_not_found" }, 404);
      }
      if (action === "status" && request.method === "POST") {
        let body; try { body = await request.json(); } catch { return json({ error: "invalid_json" }, 400); }
        const job = await getJob(env, id); if (!job) return json({ error: "job_not_found" }, 404);
        job.status = ["running", "failed"].includes(body.status) ? body.status : job.status;
        if (body.error) job.error = String(body.error).slice(0, 500);
        await saveJob(env, id, job); return json({ ok: true });
      }
      if (action === "result" && request.method === "POST") {
        let body; try { body = await request.json(); } catch { return json({ error: "invalid_json" }, 400); }
        if (typeof body.apk_base64 !== "string" || body.apk_base64.length > 24 * 1024 * 1024 || !body.apk_base64.startsWith("UEs")) return json({ error: "invalid_result" }, 413);
        const job = await getJob(env, id); if (!job) return json({ error: "job_not_found" }, 404);
        await env.JOBS.put(jobKey(id, "output"), body.apk_base64, { expirationTtl: TTL });
        await env.JOBS.delete(jobKey(id, "input"));
        job.status = "completed"; job.output_filename = String(body.filename || "translated.apk").replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 100);
        job.completed_at = new Date().toISOString(); await saveJob(env, id, job); return json({ ok: true });
      }
    }
    return json({ error: "not_found" }, 404);
  }
};
