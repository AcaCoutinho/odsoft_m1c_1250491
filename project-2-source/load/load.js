// Load on one service, through its gateway. Run it with ../load.sh, which sets these variables and keeps the results.
// The requests arrive at a fixed rate, whether or not the previous ones were answered (open model): a slow service
// does not reduce the load it gets, as it would with a fixed number of clients.
import http from 'k6/http';
import { check, fail } from 'k6';

const { SERVICE, LIBRARY, USERS, PASSWORD, PROFILE } = __ENV;
const LOW = Number(__ENV.LOW); // requests per second
const HIGH = Number(__ENV.HIGH);
const WARMUP = Number(__ENV.WARMUP); // seconds
const DURATION = Number(__ENV.DURATION);

const elastic = PROFILE === 'elastic';
const vus = { preAllocatedVUs: Math.max(10, Math.ceil(HIGH / 4)), maxVUs: Math.max(20, HIGH) };
// Low, a quick rise, high, a quick fall, and low for long enough to see the resources being released
const stages = [
    { target: LOW, duration: `${Math.round(DURATION * 0.1)}s` },
    { target: HIGH, duration: `${Math.round(DURATION * 0.05)}s` },
    { target: HIGH, duration: `${Math.round(DURATION * 0.4)}s` },
    { target: LOW, duration: `${Math.round(DURATION * 0.05)}s` },
    { target: LOW, duration: `${Math.round(DURATION * 0.4)}s` },
];

export const options = {
    discardResponseBodies: true,
    summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
    scenarios: {
        // Java starts slow: these requests are sent but are not part of the results
        warmup: { executor: 'constant-arrival-rate', rate: LOW, duration: `${WARMUP}s`, gracefulStop: '0s', ...vus },
        main: elastic
            ? { executor: 'ramping-arrival-rate', startTime: `${WARMUP}s`, startRate: LOW, stages, ...vus }
            : { executor: 'constant-arrival-rate', startTime: `${WARMUP}s`, rate: HIGH, duration: `${DURATION}s`, ...vus },
    },
    // Acceptance criteria, explained in docs/project-2/protocolo-medicao.md
    thresholds: {
        'http_req_failed{scenario:main}': ['rate<0.01'],
        'http_req_duration{scenario:main}': [`p(95)<${__ENV.MAX_P95}`],
        // Requests that were not sent because all the clients were waiting: the rate was not reached
        'dropped_iterations{scenario:main}': [`count<${Math.ceil(HIGH * DURATION * 0.01)}`],
        'http_reqs{scenario:main}': ['count>0'], // always true: without it the summary does not have this number
    },
};

function login(username) {
    return http.post(`${USERS}/api/public/login`, JSON.stringify({ username, password: PASSWORD }),
        { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' }, timeout: '10s' });
}

export function setup() {
    const token = login('manuel@gmail.com').headers.Authorization;
    if (!token) fail(`login refused at ${USERS}`);
    return `Bearer ${token}`;
}

const random = (n) => Math.floor(Math.random() * n);

// The books of seed.sql: the same formula, with the check digit
function isbn(n) {
    const digits = `9791${String(n).padStart(8, '0')}`;
    const sum = [...digits].reduce((total, digit, i) => total + Number(digit) * (i % 2 ? 3 : 1), 0);
    return digits + ((10 - (sum % 10)) % 10);
}

function library(get, post) {
    const n = random(100);
    if (n < 50) return get('book', `${LIBRARY}/api/books/${isbn(1 + random(5000))}`);
    // Four digits are in the title of about 15 books
    if (n < 75) return get('title', `${LIBRARY}/api/books?title=${String(random(500)).padStart(4, '0')}`);
    if (n < 90) return post('search', `${LIBRARY}/api/books/search`,
        { page: { number: 1 + random(20), limit: 10 }, query: { title: 'Livro', genre: '', authorName: '' } });
    return get('author', `${LIBRARY}/api/authors/${1000001 + random(500)}/books`);
}

function users(get) {
    return random(100) < 20 ? login('manuel@gmail.com') : get('me', `${USERS}/api/users/me`);
}

export default function (token) {
    const params = (name) => ({
        headers: { Authorization: token, 'Content-Type': 'application/json' }, tags: { name }, timeout: '10s',
    });
    const get = (name, url) => http.get(url, params(name));
    const post = (name, url, body) => http.post(url, JSON.stringify(body), params(name));
    check(SERVICE === 'library' ? library(get, post) : users(get), { 200: (response) => response.status === 200 });
}

export function handleSummary(data) {
    delete data.setup_data; // the token of the session must not be kept with the results
    const value = (metric, stat) => data.metrics[`${metric}{scenario:main}`]?.values[stat] ?? 0;
    const count = value('http_reqs', 'count');
    const row = [
        count, (count / DURATION).toFixed(1), value('dropped_iterations', 'count'),
        (value('http_req_failed', 'rate') * 100).toFixed(2),
        ...['med', 'p(95)', 'p(99)', 'max'].map((stat) => value('http_req_duration', stat).toFixed(1)),
    ].join();
    return {
        '/results/summary.json': JSON.stringify(data, null, 2),
        '/results/summary.csv': `requests,per_second,not_sent,errors_pct,p50_ms,p95_ms,p99_ms,max_ms\n${row}\n`,
    };
}
