// How often does the cache help? Plays a day of a help page: a few questions are asked all the time, many are rare,
// people use their own words, and some questions are unique because they hold an order number or a phone number.
import exec from 'k6/execution';
import { Counter } from 'k6/metrics';
import { GATEWAY, chat, makeKey } from './common.js';

const TOPICS = JSON.parse(open('./questions.json'));
const CALLS = Number(__ENV.CALLS || 2000);
const UNIQUE = Number(__ENV.UNIQUE || 0.3);      // 3 of 10 questions are about one special order or person

const results = { hit: new Counter('cache_hit'), miss: new Counter('cache_miss'), skip: new Counter('cache_skip') };

export const options = {
    scenarios: { day: { executor: 'shared-iterations', vus: Number(__ENV.USERS || 5), iterations: CALLS, maxDuration: '15m' } },
    thresholds: { http_req_failed: ['rate<0.001'] },
};

export function setup() { return makeKey('replay', 60); }

// The same "random" numbers in every run, so two runs can be compared.
function random(seed) {
    let x = (seed * 2654435761) >>> 0;
    return () => { x ^= x << 13; x >>>= 0; x ^= x >>> 17; x ^= x << 5; x >>>= 0; return x / 4294967296; };
}

// Topic 1 is asked twice as often as topic 2, three times as often as topic 3, and so on.
const weights = TOPICS.map((_, i) => 1 / (i + 1));
const sum = weights.reduce((a, b) => a + b);

function question(n) {
    const next = random(n + 1);
    next();
    if (next() < UNIQUE) {
        return next() < 0.5 ? `Where is my order ${10000 + n}?` : `Please call me back on 98${String(10000000 + n).slice(-8)}.`;
    }
    let point = next() * sum;
    const topic = TOPICS[Math.max(0, weights.findIndex((w) => (point -= w) < 0))];
    return topic[Math.floor(next() * topic.length)];
}

export default function (data) {
    const answer = chat(GATEWAY, data.key, question(exec.scenario.iterationInTest));
    const state = answer.headers['X-Sentinel-Cache'];
    if (results[state]) results[state].add(1);
}

export function handleSummary(data) {
    const n = (name) => (data.metrics[name] ? data.metrics[name].values.count : 0);
    const [hit, miss, skip] = [n('cache_hit'), n('cache_miss'), n('cache_skip')];
    const all = hit + miss + skip;
    const line = (label, x) => `${label.padEnd(34)}${String(x).padStart(6)}  ${((x / all) * 100).toFixed(1).padStart(5)}%\n`;
    return { stdout: `\n${line('from the cache, 0 tokens', hit)}${line('sent to the model', miss)}`
            + `${line('not allowed in the cache (PII)', skip)}\nfailed: ${(data.metrics.http_req_failed.values.rate * 100).toFixed(2)}%\n\n` };
}
