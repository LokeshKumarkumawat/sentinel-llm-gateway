// Shared by all load tests: makes a team, an app and a key, and sends one chat.
import http from 'k6/http';

export const GATEWAY = __ENV.GATEWAY || 'http://localhost:8080';
export const PROVIDER = __ENV.PROVIDER || 'http://localhost:8088';

export function makeKey(name, cacheMinutes) {
    const admin = { headers: { 'X-Admin-Token': __ENV.SENTINEL_ADMIN_TOKEN, 'Content-Type': 'application/json' } };
    const post = (path, body, method = 'POST') => {
        const answer = http.request(method, `${GATEWAY}/admin/${path}`, JSON.stringify(body), admin);
        if (answer.status !== 200) throw new Error(`${path}: ${answer.status} ${answer.body}`);
        return answer.json();
    };
    const team = post('teams', { name: `${name}-${Date.now()}`, monthlyTokenLimit: 1e12, redisDownPolicy: 'OPEN' }).teamId;
    const app = post(`teams/${team}/apps`, { name: 'load', monthlyTokenLimit: 1e12, requestsPerMinute: 1e7, burst: 1e6 }).appId;
    post(`apps/${app}/policy`, { maskPii: true, injectionMode: 'MONITOR', cacheMinutes }, 'PUT');
    return { team, key: post(`apps/${app}/keys`, {}).key };
}

export function chat(url, key, question, model = 'load-chat') {
    return http.post(`${url}/v1/chat/completions`,
        JSON.stringify({ model, messages: [{ role: 'user', content: question }] }),
        { headers: { Authorization: `Bearer ${key}`, 'Content-Type': 'application/json' }, tags: { name: 'chat' } });
}
