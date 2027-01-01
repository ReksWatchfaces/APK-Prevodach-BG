const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, Authorization",
  "Access-Control-Max-Age": "86400"
};
const LANGUAGES = ["bg", "en", "el", "ru", "uk", "vi", "zh", "it", "es"];
const TTL = 86400;
const MAX_CHUNK = 2 * 1024 * 1024;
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
function cleanName(value) { return String(value || "translated.apk").replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 100); }
function validReleaseUrl(value) {
  try {
    const u = new URL(value);
    return u.protocol === "https:" && u.hostname === "github.com" &&
      /^\/[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+\/releases\/download\/[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+\.apk$/i.test(u.pathname);
  } catch { return false; }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") return new Response(null, { headers: cors });
    if (url.pathname === "/" || url.pathname === "/health") {
      return json({ ok: true, service: env.APP_NAME || "APK Преводач BG", version: "4", status: "worker_online", storage: env.JOBS ? "private-kv-chunked" : "not-configured", dispatch_configured: !!(env.GITHUB_TOKEN && env.GITHUB_REPOSITORY), auth_configured: !!env.APP_API_KEY && !!env.JOB_SECRET });
    }
    if (url.pathname === "/api/auth/check" && request.method === "GET") {
      if (!authorized(request, env.APP_API_KEY)) return json({ ok: false, error: "unauthorized", message: "APP_API_KEY не съвпада с ключа в Cloudflare." }, 401);
      return json({ ok: true, authenticated: true, service: "APK Преводач BG" });
    }

    // OPUS-MT text-only endpoint: APK binaries never pass through this route.
    // The Android client sends extracted strings in bounded batches.
    if (url.pathname === "/api/opus/translate" && request.method === "POST") {
      if (!authorized(request, env.APP_API_KEY) && !authorized(request, env.JOB_SECRET)) return json({ error: "unauthorized" }, 401);
      if (!env.HF_TOKEN) return json({ error: "opus_not_configured", message: "Добави HF_TOKEN като Cloudflare Worker secret." }, 503);
      let body;
      try { body = await request.json(); } catch { return json({ error: "invalid_json" }, 400); }
      const source = body?.source_language || "ru";
      const target = body?.target_language;
      const texts = body?.texts;
      const allowed = new Set(["bg", "en", "el", "ru", "uk", "vi", "zh", "it", "es"]);
      if (!allowed.has(target) || !["ru", "en"].includes(source) || source === target) return json({ error: "unsupported_language_pair" }, 400);
      if (!Array.isArray(texts) || texts.length < 1 || texts.length > 32 || texts.some(x => typeof x !== "string" || x.length > 4000)) {
        return json({ error: "invalid_text_batch", message: "Изпращай между 1 и 32 текста, всеки до 4000 знака." }, 400);
      }
      const model = "Helsinki-NLP/opus-mt-" + source + "-" + target;
      const response = await fetch("https://router.huggingface.co/hf-inference/models/" + model, {
        method: "POST",
        headers: { "Authorization": "Bearer " + env.HF_TOKEN, "Content-Type": "application/json" },
        body: JSON.stringify({ inputs: texts, options: { wait_for_model: true } })
      });
      const payload = await response.json().catch(() => null);
      if (!response.ok) return json({ error: "opus_upstream_error", upstream_status: response.status, message: payload?.error || "OPUS-MT услугата не върна успешен отговор." }, 502);
      const translated = Array.isArray(payload) ? payload.map(x => x?.translation_text) : [payload?.translation_text];
      if (translated.length !== texts.length || translated.some(x => typeof x !== "string" || !x.trim())) {
        return json({ error: "opus_invalid_response", message: "OPUS-MT върна непълен или празен резултат." }, 502);
      }
      return json({ ok: true, model, source_language: source, target_language: target, translations: translated });
    }

    if (!env.JOBS) return json({ error: "storage_not_configured", message: "Worker KV binding JOBS не е конфигуриран." }, 503);

    if (url.pathname === "/api/jobs" && request.method === "POST") {
      if (!authorized(request, env.APP_API_KEY)) return json({ error: "unauthorized" }, 401);
      if (!env.GITHUB_TOKEN || !env.GITHUB_REPOSITORY || !env.JOB_SECRET) return json({ error: "processor_not_configured" }, 503);
      let body;
      try { body = await request.json(); } catch { return json({ error: "invalid_json" }, 400); }
      const language = body?.target_language;
      const apk = body?.apk_base64;
      const sourceUrl = typeof body?.source_url === "string" ? body.source_url.trim() : "";
      if (!LANGUAGES.includes(language)) return json({ error: "invalid_language", supported: LANGUAGES }, 400);
      if (!!sourceUrl === (typeof apk === "string" && apk.length > 0)) return json({ error: "choose_one_source", message: "Посочи или GitHub Release URL, или APK файл." }, 400);
      if (sourceUrl && !validReleaseUrl(sourceUrl)) return json({ error: "invalid_source_url", message: "Поддържат се само директни HTTPS линкове към .apk файл в GitHub Releases." }, 400);
      if (apk && (apk.length < 8 || apk.length > 24 * 1024 * 1024 || !apk.startsWith("UEs"))) return json({ error: "apk_size_invalid", message: "Каченият APK трябва да е валиден и до около 18 MB. За по-големи файлове използвай GitHub Release URL." }, 413);
      const filename = cleanName(body?.filename || (sourceUrl ? new URL(sourceUrl).pathname.split("/").pop() : "input.apk"));
      const id = crypto.randomUUID().replace(/-/g, "");
      if (apk) await env.JOBS.put(jobKey(id, "input"), apk, { expirationTtl: TTL });
      const job = { id, filename, language, status: "queued", source_type: sourceUrl ? "github_release" : "upload", ...(sourceUrl ? { source_url: sourceUrl } : {}), created_at: new Date().toISOString() };
      await saveJob(env, id, job);
      const endpoint = `https://api.github.com/repos/${env.GITHUB_REPOSITORY}/actions/workflows/translate-rebuild-sign.yml/dispatches`;
      const response = await fetch(endpoint, {
        method: "POST",
        headers: { "Authorization": `Bearer ${env.GITHUB_TOKEN}`, "Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28", "User-Agent": "APK-Prevodach-BG-Worker", "Content-Type": "application/json" },
        body: JSON.stringify({ ref: env.GITHUB_BRANCH || "opus-text-api-prototype", inputs: { job_id: id, target_language: language, source_url: sourceUrl } })
      });
      if (!response.ok) {
        const githubBody = await response.text().catch(() => "");
        let githubMessage = "";
        try { githubMessage = JSON.parse(githubBody)?.message || ""; } catch {}
        // Keep diagnostics useful without returning request headers, tokens, or raw response data.
        githubMessage = String(githubMessage).replace(/[\\r\\n\\t]+/g, " ").slice(0, 300);
        const diagnostic = `GitHub Actions отказа заявката (HTTP ${response.status})${githubMessage ? ": " + githubMessage : "."}`;
        if (apk) await env.JOBS.delete(jobKey(id, "input"));
        await saveJob(env, id, { id, status: "failed", error: diagnostic });
        return json({ error: "github_dispatch_failed", status: response.status, message: diagnostic }, 502);
      }
      return json({ ok: true, job_id: id, status: "queued" }, 202);
    }

    const statusMatch = url.pathname.match(/^\/api\/jobs\/([a-f0-9]{32})$/);
    if (statusMatch && request.method === "GET") {
      if (!authorized(request, env.APP_API_KEY)) return json({ error: "unauthorized" }, 401);
      const job = await getJob(env, statusMatch[1]);
      return job ? json(job) : json({ error: "job_not_found" }, 404);
    }
    const chunkDownload = url.pathname.match(/^\/api\/jobs\/([a-f0-9]{32})\/download\/(\d+)$/);
    if (chunkDownload && request.method === "GET") {
      if (!authorized(request, env.APP_API_KEY)) return json({ error: "unauthorized" }, 401);
      const id = chunkDownload[1], index = Number(chunkDownload[2]), job = await getJob(env, id);
      if (!job || job.status !== "completed" || !Number.isInteger(index) || index < 0 || index >= job.output_chunks) return json({ error: "chunk_not_ready" }, 409);
      const chunk = await env.JOBS.get(jobKey(id, `output:${index}`));
      return chunk ? json({ index, total: job.output_chunks, chunk_base64: chunk }) : json({ error: "chunk_expired" }, 404);
    }
    const downloadMatch = url.pathname.match(/^\/api\/jobs\/([a-f0-9]{32})\/download$/);
    if (downloadMatch && request.method === "GET") {
      if (!authorized(request, env.APP_API_KEY)) return json({ error: "unauthorized" }, 401);
      const id = downloadMatch[1], job = await getJob(env, id);
      if (!job || job.status !== "completed") return json({ error: "result_not_ready" }, 409);
      if (job.output_chunks) return json({ error: "chunked_download", chunks: job.output_chunks, filename: job.output_filename }, 409);
      const apk = await env.JOBS.get(jobKey(id, "output"));
      return apk ? json({ filename: job.output_filename || "translated.apk", apk_base64: apk }) : json({ error: "result_expired" }, 404);
    }

    const internal = url.pathname.match(/^\/api\/internal\/jobs\/([a-f0-9]{32})\/(input|result|result-chunk|status)$/);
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
      if (action === "result-chunk" && request.method === "POST") {
        let body; try { body = await request.json(); } catch { return json({ error: "invalid_json" }, 400); }
        const job = await getJob(env, id);
        if (!job) return json({ error: "job_not_found" }, 404);
        const index = Number(body.index), total = Number(body.total), chunk = body.chunk_base64;
        if (!Number.isInteger(index) || !Number.isInteger(total) || total < 1 || total > 200 || index < 0 || index >= total || typeof chunk !== "string" || chunk.length < 4 || chunk.length > MAX_CHUNK) return json({ error: "invalid_chunk" }, 400);
        await env.JOBS.put(jobKey(id, `output:${index}`), chunk, { expirationTtl: TTL });
        if (index === total - 1) {
          job.status = "completed"; job.output_chunks = total; job.output_filename = cleanName(body.filename || "translated.apk"); job.completed_at = new Date().toISOString();
          await env.JOBS.delete(jobKey(id, "input")); await saveJob(env, id, job);
        }
        return json({ ok: true, index, total });
      }
      if (action === "result" && request.method === "POST") {
        let body; try { body = await request.json(); } catch { return json({ error: "invalid_json" },  400); }
        if (typeof body.apk_base64 !== "string" || body.apk_base64.length > 24 * 1024 * 1024 || !body.apk_base64.startsWith("UEs")) return json({ error: "invalid_result" }, 413);
        const job = await getJob(env, id); if (!job) return json({ error: "job_not_found" }, 404);
        await env.JOBS.put(jobKey(id, "output"), body.apk_base64, { expirationTtl: TTL });
        await env.JOBS.delete(jobKey(id, "input"));
        job.status = "completed"; job.output_filename = cleanName(body.filename); job.completed_at = new Date().toISOString(); await saveJob(env, id, job); return json({ ok: true });
      }
    }
    return json({ error: "not_found" }, 404);
  }
};
