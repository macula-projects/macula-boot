/* Copyright (c) 2026 Macula. Licensed under the Apache License, Version 2.0. */
/**
 * 可复用：统一 Axios 请求入口，业务传普通 params/data，拦截器完成双向加解密。
 * 依赖 Axios 和 crypto-client.js；适用于当前 Gateway 协议及统一 Result 响应。
 * 业务项目通常只需调整 getToken 和调用地址；onTrace 仅用于演示诊断。
 */
(function (root) {
    'use strict';
    const axios = typeof module === 'object' ? require('./vendor/axios.min.js') : root.axios;
    const crypto = typeof module === 'object' ? require('./crypto-client.js') : root.MaculaCrypto;
    const KEY_PATH = '/gateway/protect/key';
    const URLS_PATH = '/gateway/protect/urls';
    const SESSION_KEY_TTL_MS = 5 * 60 * 1000;
    const CRYPTO_ERROR_CODE = 'B0401';

    /**
     * 创建统一 Axios 请求实例：业务使用 get/post，拦截器完成参数加密和 data 解密。
     * 密钥使用 WeakMap 按 Axios config 隔离，不挂在可序列化的 config 或诊断信息中。
     *
     * @param {Object} [options] 实例配置。
     * @param {string} [options.baseURL] 同源网关地址，默认使用当前页面 origin。
     * @param {Function} [options.getToken] 从现有登录态读取 Token，可返回 Promise；仅用于受保护请求。
     * @param {Function} [options.onTrace] 可选诊断回调，可能收到业务明文，生产接入应省略。
     * @param {string|Function} [options.adapter='fetch'] Axios adapter；业务默认保留 fetch。
     * @param {number} [options.timeout=20000] 请求超时，单位毫秒。
     * @returns {Object} Axios 实例，额外提供 loadCryptoMetadata(force) 刷新公钥与保护清单。
     */
    function createRequest({
        baseURL = root.location ? root.location.origin : 'http://localhost',
        getToken = () => '',
        onTrace,
        adapter = 'fetch',
        timeout = 20000
    } = {}) {
        if (!axios || !crypto) throw new Error('Axios 或加密资源加载失败，请检查同源脚本。');
        const base = new URL(baseURL, root.location ? root.location.href : 'http://localhost');
        const defaults = { baseURL: base.href, adapter, timeout };
        const request = axios.create(defaults);
        // 元数据使用独立实例，避免公钥和保护清单请求再次触发业务拦截器。
        const metadataRequest = axios.create({
            ...defaults,
            fetchOptions: { redirect: 'error', cache: 'no-store' }
        });
        const contexts = new WeakMap();
        let metadata;
        let pending;
        const sessionStorageKey = 'macula.crypto-demo.session-key:' + base.origin;
        let sessionKey = restoreSessionKey();

        /** 安全通知可选诊断订阅者，不让面板错误影响请求。 */
        function trace(event) {
            // 诊断面板是可选订阅者，订阅失败不能改变业务请求的发送或返回结果。
            if (onTrace) {
                try {
                    onTrace(event);
                } catch (_) {
                    /* 不记录可能包含明文或 Token 的异常。 */
                }
            }
        }

        /** 从同源标签页恢复未过期的密钥。存储不可用时仍可在当前页面运行。 */
        function restoreSessionKey() {
            try {
                const stored = root.location && root.sessionStorage?.getItem(sessionStorageKey);
                if (!stored) return;
                const candidate = JSON.parse(stored);
                const now = Date.now();
                if (
                    candidate &&
                    typeof candidate.publicKey === 'string' && /^04[0-9a-f]{128}$/i.test(candidate.publicKey) &&
                    typeof candidate.key === 'string' && /^[0-9a-f]{32}$/i.test(candidate.key) &&
                    typeof candidate.wrappedKey === 'string' && /^04[0-9a-f]{256}$/i.test(candidate.wrappedKey) &&
                    Number.isSafeInteger(candidate.expiresAt) &&
                    candidate.expiresAt > now && candidate.expiresAt <= now + SESSION_KEY_TTL_MS
                ) return candidate;
            } catch (_) {
                // 存储可能被禁用，或者旧记录不是有效 JSON。
            }
            try {
                if (root.location) root.sessionStorage?.removeItem(sessionStorageKey);
            } catch (_) {
                // 无法清理时按无有效缓存处理。
            }
        }

        /** 同一公钥在固定期限内复用密钥和封装值，刷新清单不延长期限。 */
        function getSessionKey(publicKey) {
            const now = Date.now();
            if (!sessionKey || sessionKey.publicKey !== publicKey || now >= sessionKey.expiresAt) {
                const key = crypto.newKey();
                sessionKey = {
                    key,
                    publicKey,
                    wrappedKey: crypto.wrapKey(key, publicKey),
                    expiresAt: now + SESSION_KEY_TTL_MS
                };
                try {
                    if (root.location) root.sessionStorage?.setItem(sessionStorageKey, JSON.stringify(sessionKey));
                } catch (_) {
                    // 存储受限时仍保留当前页面中的密钥。
                }
            }
            return sessionKey;
        }

        /** 只清除这次失败使用的密钥材料，避免清除并发请求已经换好的密钥。 */
        function discardSessionKey(failedKey) {
            if (sessionKey !== failedKey) return;
            sessionKey = undefined;
            try {
                if (root.location) root.sessionStorage?.removeItem(sessionStorageKey);
            } catch (_) {
                // 存储不可用时仅清除页面内存。
            }
        }

        /** 异步取 Token 或签名期间若刷新元数据，终止尚未发送的请求。 */
        function requireCurrentMetadata(settings) {
            if (settings !== metadata)
                throw new Error('网关保护配置已刷新，请重新发起请求。');
        }

        /** 清单是只读请求，遇到加密异常时允许重取公钥并重试一次。 */
        async function fetchCryptoMetadata(forcePublicKey, retry = true) {
            let publicKey = sessionKey?.publicKey;
            if (forcePublicKey || !sessionKey || Date.now() >= sessionKey.expiresAt) {
                const keyResponse = await metadataRequest.get(new URL(KEY_PATH, base).href);
                publicKey = crypto.resultData(keyResponse.data);
            }
            const material = getSessionKey(publicKey);
            const { key, wrappedKey } = material;
            const urls = await metadataRequest.get(new URL(URLS_PATH, base).href, {
                headers: { 'sm4-key': wrappedKey, 'sym-alg': 'SM4' }
            });
            if (urls.data?.code === CRYPTO_ERROR_CODE) {
                discardSessionKey(material);
                if (retry) return fetchCryptoMetadata(true, false);
            }
            const encryptedUrls = crypto.resultData(urls.data);
            let protectUrls;
            try {
                if (typeof encryptedUrls !== 'string' || !encryptedUrls)
                    throw new Error('网关未返回加密保护清单。');
                protectUrls = JSON.parse(crypto.decrypt(encryptedUrls, key));
            } catch (error) {
                discardSessionKey(material);
                if (retry) return fetchCryptoMetadata(true, false);
                throw error;
            }
            if (
                !protectUrls ||
                !Array.isArray(protectUrls.crypto) ||
                !Array.isArray(protectUrls.sign) ||
                [...protectUrls.crypto, ...protectUrls.sign].some(
                    (pattern) =>
                        typeof pattern !== 'string' ||
                        !pattern.startsWith('/') ||
                        /[\r\n]/.test(pattern) ||
                        /\{[^}]*:/.test(pattern) ||
                        pattern.replace(/\{[^{}]+\}/g, '').match(/[{}]/)
                )
            ) {
                throw new Error('保护清单格式无效，或包含前端尚不支持的正则路径变量。');
            }
            return { publicKey, protectUrls };
        }

        /**
         * 缓存公钥及保护清单，合并并发加载；网关重启后可 force 刷新。
         * 加载失败会阻止加密请求，不自动退回明文，也不自动重放业务请求。
         */
        async function loadCryptoMetadata(force = false) {
            if (!force && metadata) return metadata;
            if (pending) return pending;
            if (force) metadata = null;
            pending = fetchCryptoMetadata(force).then((settings) => {
                metadata = settings;
                return settings;
            });
            try {
                return await pending;
            } finally {
                pending = null;
            }
        }

        /** 业务请求失败后更新元数据，保留原始错误并禁止重发业务。 */
        function refreshAfterCryptoFailure(context) {
            if (context.settings !== metadata) return;
            discardSessionKey(context.material);
            loadCryptoMetadata(true).catch(() => {});
        }

        /** 请求拦截器运行在 Axios 默认 JSON 序列化之前，直接接收普通 params/data。 */
        request.interceptors.request.use(async (config) => {
            const url = new URL(request.getUri(config), base);
            // 跨源和元数据调用不附加 Token 或加密材料；未保护路径也保持普通 Axios 行为。
            if (
                url.origin !== base.origin ||
                url.pathname === KEY_PATH ||
                url.pathname === URLS_PATH
            )
                return config;
            if (config.signal && config.signal.aborted) throw new axios.CanceledError('请求已取消');
            const settings = await loadCryptoMetadata();
            if (config.signal && config.signal.aborted) throw new axios.CanceledError('请求已取消');
            const encrypted = settings.protectUrls.crypto.some((pattern) =>
                crypto.matches(pattern, url.pathname)
            );
            const signed = settings.protectUrls.sign.some((pattern) =>
                crypto.matches(pattern, url.pathname)
            );
            if (!encrypted && !signed) return config;
            const headers = axios.AxiosHeaders.from(config.headers);
            if (!headers.has('Authorization') && !config.auth) {
                const token = ((await getToken()) || '').trim().replace(/^Bearer\s+/i, '');
                if (/[\r\n]/.test(token)) throw new Error('Token 不能含换行。');
                if (token) headers.set('Authorization', 'Bearer ' + token);
            }
            if (
                ['sm4-key', 'sym-alg', 'signature', 'timestamp', 'nonce', 'algorithm'].some(
                    (name) => headers.has(name)
                )
            )
                throw new Error('请传普通业务请求，避免重复添加加密头。');
            if (config.responseType && !['json', 'text'].includes(config.responseType))
                throw new Error('受保护接口只支持 JSON 响应，不支持流或文件下载。');
            const method = config.method.toUpperCase();
            let plain = null;
            if (method === 'GET' || method === 'DELETE') {
                if (config.data != null)
                    throw new Error('受保护 GET/DELETE 不支持 Body，请使用 params。');
                if (url.search && encrypted) plain = crypto.queryString(url.searchParams);
            } else if (['POST', 'PUT', 'PATCH'].includes(method)) {
                if (url.search && encrypted)
                    throw new Error('当前网关不会解密 POST/PUT/PATCH 的 Query，请使用 JSON data。');
                if (config.data != null) {
                    const contentType = headers.getContentType();
                    if (
                        contentType &&
                        String(contentType).split(';')[0].trim().toLowerCase() !==
                            'application/json'
                    ) {
                        throw new Error(
                            '受保护请求只支持 application/json，不支持 FormData 或文件上传。'
                        );
                    }
                    const data = config.data;
                    if (
                        typeof data === 'object' &&
                        !Array.isArray(data) &&
                        Object.prototype.toString.call(data) !== '[object Object]'
                    ) {
                        throw new Error('受保护请求只支持普通 JSON data。');
                    }
                    plain = typeof data === 'string' ? data : JSON.stringify(data);
                    try {
                        JSON.parse(plain);
                    } catch (_) {
                        throw new Error('请求 data 不是有效 JSON。');
                    }
                    headers.setContentType('application/json');
                }
            } else throw new Error('当前加密协议不支持 ' + method + ' 方法。');
            requireCurrentMetadata(settings);
            const material = getSessionKey(settings.publicKey);
            const { key, wrappedKey } = material;
            const context = { key, raw: null, encrypted, material, settings };
            headers.delete('Content-Length');
            headers.set('sm4-key', wrappedKey);
            if (encrypted) headers.set('sym-alg', 'SM4');
            if (encrypted && plain !== null) {
                const cipher = crypto.encrypt(plain, context.key);
                if (method === 'GET' || method === 'DELETE')
                    url.search = new URLSearchParams({ data: cipher }).toString();
                else config.data = { data: cipher };
            }
            if (signed) {
                // 固定最终 Body 文本后计算摘要，后续不得再运行调用方 transformRequest 改写字节。
                const body =
                    ['POST', 'PUT', 'PATCH'].includes(method) && config.data != null
                        ? encrypted
                            ? JSON.stringify(config.data)
                            : plain
                        : null;
                const signing = await crypto.signRequest(
                    url,
                    body,
                    context.key,
                    String(Date.now()),
                    crypto.newKey()
                );
                if (config.signal && config.signal.aborted)
                    throw new axios.CanceledError('请求已取消');
                requireCurrentMetadata(settings);
                for (const name of ['signature', 'timestamp', 'nonce', 'algorithm'])
                    headers.set(name, signing[name]);
                if (body !== null) {
                    config.data = body;
                    config.transformRequest = [(data) => data];
                }
                // 只发布安全字段；签名输入中的明文密钥不能进入诊断回调。
                trace({ stage: 'signature', ...signing });
            }
            config.url = url.href;
            config.baseURL = undefined;
            config.params = undefined;
            config.paramsSerializer = undefined;
            config.headers = headers;
            // 固定使用创建实例时选定的适配器；官方 fetch adapter 可明确禁止加密请求重定向。
            config.adapter = adapter;
            config.fetchOptions = { ...config.fetchOptions, redirect: 'error', cache: 'no-store' };
            const transforms = config.transformResponse || [];
            config.transformResponse = [
                (raw) => {
                    context.raw = raw;
                    return raw;
                },
                ...[].concat(transforms)
            ];
            contexts.set(config, context);
            const visibleHeaders = headers.toJSON();
            // AxiosHeaders 保留调用方大小写。诊断不能暴露 Token 或可复用的封装值。
            for (const name of Object.keys(visibleHeaders)) {
                if (name.toLowerCase() === 'authorization') visibleHeaders[name] = 'Bearer [已隐藏]';
                if (name.toLowerCase() === 'sm4-key') visibleHeaders[name] = '[已隐藏]';
            }
            trace({
                stage: 'request',
                plain,
                request: {
                    method,
                    url: url.pathname + url.search,
                    headers: visibleHeaders,
                    body:
                        config.data == null
                            ? null
                            : typeof config.data === 'string'
                            ? config.data
                            : JSON.stringify(config.data)
                }
            });
            return config;
        });

        /** 响应拦截器在默认 JSON 解析后还原 data，并返回统一 Result 给业务。 */
        request.interceptors.response.use(
            (response) => {
                const context = contexts.get(response.config);
                try {
                    let result = response.data;
                    if (context) {
                        trace({ stage: 'response', raw: context.raw });
                        if (response.status !== 204 && response.status !== 205) {
                            if (typeof result === 'string') {
                                try {
                                    result = JSON.parse(result);
                                } catch (_) {
                                    throw new Error('受保护接口响应不是 JSON。');
                                }
                            }
                            if (
                                result &&
                                result.success === true &&
                                context.encrypted &&
                                result.code === crypto.SUCCESS_CODE &&
                                result.data != null
                            ) {
                                try {
                                    result.data = crypto.decodeData(
                                        crypto.decrypt(result.data, context.key)
                                    );
                                } catch (error) {
                                    refreshAfterCryptoFailure(context);
                                    throw error;
                                }
                                trace({ stage: 'decoded', data: result.data });
                            }
                        }
                    }
                    if (context && result?.code === CRYPTO_ERROR_CODE)
                        refreshAfterCryptoFailure(context);
                    if (result && typeof result === 'object' && 'success' in result)
                        crypto.resultData(result);
                    return result;
                } finally {
                    if (context) context.key = null;
                    contexts.delete(response.config);
                }
            },
            (error) => {
                const config = error.config || (error.response && error.response.config);
                const context = config && contexts.get(config);
                if (context) {
                    trace({ stage: 'response', raw: context.raw });
                    context.key = null;
                    contexts.delete(config);
                }
                // HTTP、超时、取消保留 AxiosError，不自动重试，也不把失败伪装成空数据。
                return Promise.reject(error);
            }
        );
        request.loadCryptoMetadata = loadCryptoMetadata;
        return request;
    }

    const api = { createRequest };
    if (typeof module === 'object') module.exports = api;
    else root.MaculaRequest = api;
})(globalThis);
