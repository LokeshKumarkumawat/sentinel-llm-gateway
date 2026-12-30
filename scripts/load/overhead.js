// How many milliseconds does Sentinel add? Calls the fake provider directly, then through Sentinel, with the same load.
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { GATEWAY, PROVIDER, chat, makeKey } from './common.js';

const RATE = Number(__ENV.RATE || 200);          // calls per second
const SECONDS = Number(__ENV.SECONDS || 30);
const QUESTION = 'Please check the order of my customer. My phone number is 98765 43210 and I am in Jaipur.';

const direct = new Trend('direct', true);
const gateway = new Trend('gateway', true);

const phase = (exec, start, seconds, rate) => ({
    executor: 'constant-arrival-rate',             // keeps the speed, also when answers get slow. Anything else hides problems.
    exec, rate, timeUnit: '1s', duration: `${seconds}s`, startTime: `${start}s`,
    preAllocatedVUs: Math.ceil(RATE / 4) + 10, maxVUs: RATE * 2 + 50,
});

export const options = {
    summaryTrendStats: ['p(50)', 'p(95)', 'p(99)', 'max', 'count'],
    scenarios: {
        warmUp: phase('warmUp', 0, 20, RATE),        // Java is slow in the first seconds. Do not measure them.
        direct: phase('callDirect', 22, SECONDS, RATE),
        gateway: phase('callGateway', 24 + SECONDS, SECONDS, RATE),
    },
    thresholds: { checks: ['rate>0.999'], 'dropped_iterations{scenario:gateway}': ['count<1'] },
};

export function setup() { return makeKey('overhead', 0); }

export function warmUp(data) { chat(GATEWAY, data.key, QUESTION); }

export function callDirect(data) {
    const answer = chat(PROVIDER, data.key, QUESTION);
    check(answer, { 'direct is 200': (a) => a.status === 200 });
    direct.add(answer.timings.duration);
}

export function callGateway(data) {
    const answer = chat(GATEWAY, data.key, QUESTION);
    check(answer, { 'gateway is 200': (a) => a.status === 200 });
    gateway.add(answer.timings.duration);
}

export function handleSummary(data) {
    const m = data.metrics;
    const ms = (name, p) => m[name].values[p].toFixed(1).padStart(8);
    const added = (p) => (m.gateway.values[p] - m.direct.values[p]).toFixed(1).padStart(8);
    const dropped = m['dropped_iterations{scenario:gateway}'].values.count;
    const row = (label, cell) => `${label.padEnd(18)}${['p(50)', 'p(95)', 'p(99)'].map(cell).join('')}\n`;
    return {
        stdout: `\n${RATE} calls per second, ${m.gateway.values.count} calls through Sentinel\n\n`
            + `${'milliseconds'.padEnd(18)}     p50     p95     p99\n`
            + row('provider alone', (p) => ms('direct', p))
            + row('through Sentinel', (p) => ms('gateway', p))
            + row('Sentinel adds', added)
            + `\nfailed: ${((1 - m.checks.values.rate) * 100).toFixed(2)}%   not sent, because the machine was too slow: ${dropped}\n\n`,
    };
}
