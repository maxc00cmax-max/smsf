// The module worker entry. Everything it does lives in index.js, which is the ported handler.
import api from "./index.js";

export default {
  fetch(request, env) {
    return api.handleRequest(request, env);
  },
  async scheduled(event, env) {
    // Firestore ran TTL policies for sessions, throttle counters, audit rows and request
    // markers. On D1 the daily cron is the retention policy.
    await api.handleScheduled(env);
  }
};
