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

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") return new Response(null, { headers: cors });
    if (url.pathname === "/" || url.pathname === "/health") {
      return json({
        ok: true,
        service: env.APP_NAME || "APK Преводач BG",
        version: env.API_VERSION || "1",
        status: "worker_online",
        translation_pipeline: "not_connected"
      });
    }
    if (url.pathname === "/api/jobs" && request.method === "POST") {
      return json({
        error: "translation_backend_not_configured",
        message: "Облачният Worker е активен, но обработващият механизъм за APK все още не е свързан."
      }, 503);
    }
    return json({ error: "not_found" }, 404);
  }
};
