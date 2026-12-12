const fs = require('node:fs');
const c = require('../../main/resources/static/crypto-demo/crypto-client.js');
const {createRequest} = require('../../main/resources/static/crypto-demo/request.js');
const sm2 = require('../../main/resources/static/crypto-demo/vendor/sm2.js');
const x = JSON.parse(fs.readFileSync(0, 'utf8'));
(async () => {
    let out;
    if (x.op === 'request') {
        const trace = [];
        const request = createRequest({baseURL: x.baseUrl, getToken: () => x.token || '',
            onTrace: event => trace.push(event)});
        const url = '/consumer/api/v1/consumer';
        const result = x.kind === 'plain' ? await request.get(url + '/plain', {params: {str: x.input.str}}) : x.kind === 'get'
            ? await request.get(url + '/echo/' + encodeURIComponent(x.input.name), {params: {str: x.input.str}})
            : await request.post(url + '/user', x.input);
        out = {result, trace};
    }
    if (x.op === 'session') {
        const axios = require('../../main/resources/static/crypto-demo/vendor/axios.min.js');
        const storage = new Map();
        globalThis.location = new URL(x.baseUrl);
        Object.defineProperty(globalThis, 'sessionStorage', {value: {
            getItem: name => storage.get(name),
            setItem: (name, value) => storage.set(name, value)
        }});
        const wrapped = [];
        let publicKeyRequests = 0;
        const adapter = axios.getAdapter('fetch');
        const create = () => createRequest({baseURL: x.baseUrl, adapter: config => {
            const path = new URL(config.url).pathname;
            if (path === '/gateway/protect/key') publicKeyRequests++;
            if (path.startsWith('/consumer/')) wrapped.push(config.headers.get('sm4-key'));
            return adapter(config);
        }});
        const decoded = [];
        for (const str of ['one', 'two']) {
            const result = await create().get('/consumer/api/v1/consumer/echo/demo', {params: {str}});
            decoded.push(result.data);
        }
        out = {sameWrappedKey: wrapped.length === 2 && !!wrapped[0] && wrapped[0] === wrapped[1],
            publicKeyRequests, decoded};
    }
    if (x.op === 'wire') {
        const request = createRequest({baseURL: x.baseUrl, getToken: () => x.token || '', adapter: async config => {
            const u = new URL(config.url);
            if (u.pathname.startsWith('/gateway/')) {
                const response = await fetch(u, {headers: config.headers.toJSON()});
                return {config, status: response.status, headers: {}, data: await response.text()};
            }
            out = {url: config.url, method: config.method.toUpperCase(), body: config.data, headers: config.headers.toJSON()};
            return {config, status: 200, headers: {}, data: JSON.stringify({success:true, code:'00000', data:null})};
        }});
        if (x.kind === 'post') await request.post('/consumer/api/v1/consumer/user', x.input);
        else await request.get('/consumer/api/v1/consumer/echo/demo', {params:x.input});
    }
    if (x.op === 'decrypt') out = {plain: c.decrypt(x.cipher, x.key)};
    if (x.op === 'unwrap') out = {key: sm2.doDecrypt(x.wrapped.slice(2), x.privateKey, 1)};
    if (x.op === 'vector') {
        const key = c.newKey();
        const pair = sm2.generateKeyPairHex();
        const vector = require('../resources/crypto-demo/interop.json');
        out = {...pair, key, wrapped: c.wrapKey(key, x.publicKey), cipher: c.encrypt(vector.plain, key)};
    }
    process.stdout.write(JSON.stringify(out));
})().catch(error => { console.error(error.message); process.exitCode = 1; });
