// A calm, steady load for the chaos test. Counts every answer by its status.
import { Counter } from 'k6/metrics';
import { GATEWAY, chat, makeKey } from './common.js';

const RATE = Number(__ENV.RATE || 50);
const answers = new Counter('answers');
const codes = ['200', '429', '502', '503', '504', 'other'];

export const options = {
    summaryTrendStats: ['p(50)', 'p(99)', 'max'],
    scenarios: { steady: { executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s',
            duration: `${__ENV.SECONDS || 60}s`, preAllocatedVUs: RATE * 2, maxVUs: RATE * 20 } },
    thresholds: Object.fromEntries(codes.map((code) => [`answers{code:${code}}`, ['count>=0']])),
};

export function setup() { const made = makeKey('chaos', 0); console.log(`TEAM=${made.team}`); return made; }

export default function (data) {
    const status = String(chat(GATEWAY, data.key, 'Tell me something nice.').status);
    answers.add(1, { code: codes.includes(status) ? status : 'other' });
}

export function handleSummary(data) {
    const count = (code) => data.metrics[`answers{code:${code}}`].values.count;
    const time = data.metrics.http_req_duration.values;
    return { stdout: `${codes.filter((c) => count(c) > 0).map((c) => `HTTP_${c}=${count(c)}`).join('\n')}\n`
            + `P50=${time['p(50)'].toFixed(0)}ms\nP99=${time['p(99)'].toFixed(0)}ms\nMAX=${time.max.toFixed(0)}ms\n` };
}
