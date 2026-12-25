/** 标签页内的 BFF 会话状态；Cookie 和 OAuth 令牌由网关管理。 */
export const AUTH_KEYS = ['USER_INFO', 'MENU', 'PERMISSIONS', 'tenantId', 'tenantLabel', 'tenantStoreTenantOptions']
const LEGACY_SESSION = 'MACULA_ADMIN_SESSION_V1'
const LEGACY_TRANSACTION = 'MACULA_ADMIN_AUTH_TRANSACTION_V1'
const RETURN_PATH = 'MACULA_ADMIN_BFF_RETURN_PATH'
const listeners = new Set()
let controller
let generation = 0
let nextSessionId = 0
let session
let probe

export function authGeneration() {
    return generation
}
export function ownsGeneration(expected) {
    return expected === generation
}
export function onAuthCleared(listener) {
    listeners.add(listener)
    return () => listeners.delete(listener)
}
export function clearAuth(expectedGeneration) {
    if (expectedGeneration !== undefined && !ownsGeneration(expectedGeneration)) return false
    controller?.abort()
    session = undefined
    generation++
    try {
        sessionStorage.removeItem(LEGACY_SESSION)
        sessionStorage.removeItem(LEGACY_TRANSACTION)
        for (const key of AUTH_KEYS) sessionStorage.removeItem(key)
    } catch {
        // 浏览器禁用存储时，内存会话仍已失效。
    }
    for (const listener of listeners) listener()
    return true
}
export function clearLegacyAuthStorage() {
    try {
        if (sessionStorage.getItem(LEGACY_SESSION) !== null || sessionStorage.getItem(LEGACY_TRANSACTION) !== null) {
            clearAuth()
        }
    } catch {
        // 受限存储不会成为登录凭据来源。
    }
}
export function authTask(expectedGeneration) {
    assertCurrent(expectedGeneration)
    controller?.abort()
    controller = new AbortController()
    return controller.signal
}
export function assertCurrent(expectedGeneration, signal) {
    if (signal?.aborted || !ownsGeneration(expectedGeneration)) throw new Error('AUTH_SUPERSEDED')
}
export function readSession() {
    return session ?? null
}
export function ownsSession(context) {
    return Boolean(session && context && session.sessionId === context.sessionId && session.generation === context.generation)
}
export function commitSession(candidate) {
    assertCurrent(candidate.generation)
    session = candidate
}

class BffSessionError extends Error {
    constructor(status) {
        super('BFF_SESSION_REQUEST_FAILED')
        this.status = status
    }
}

async function requestSession(path, options) {
    const timeout = new AbortController()
    const abort = () => timeout.abort()
    const signal = options?.signal
    signal?.addEventListener('abort', abort, {once: true})
    if (signal?.aborted) abort()
    const timer = setTimeout(abort, 10000)
    let response
    try {
        response = await fetch(path, {
            credentials: 'same-origin',
            mode: 'same-origin',
            redirect: 'error',
            cache: 'no-store',
            ...options,
            signal: timeout.signal
        })
    } catch (error) {
        if (signal?.aborted) throw error
        throw new BffSessionError(503)
    } finally {
        clearTimeout(timer)
        signal?.removeEventListener('abort', abort)
    }
    if (!response.ok) throw new BffSessionError(response.status)
    return response
}

/** 从 Cookie 对应的服务端会话取得当前标签页需要的用户名与 CSRF。 */
export async function loadSession(expectedGeneration = generation, signal) {
    const response = await requestSession('/bff/session', {signal})
    const {user, csrf} = await response.json()
    assertCurrent(expectedGeneration, signal)
    if (typeof user !== 'string' || !user.trim() || typeof csrf !== 'string' || !csrf.trim()) {
        throw new Error('AUTH_INVALID_SESSION')
    }
    return {sessionId: ++nextSessionId, generation: expectedGeneration, user, csrf}
}

/** 业务接口的 401 可能表示缺少 URL 权限，交给会话端点判断是否失效。 */
export function verifySession(context) {
    if (!ownsSession(context)) return Promise.resolve()
    const active = readSession()
    if (probe?.sessionId === active.sessionId) return probe.promise
    const promise = loadSession(active.generation).then(current => {
        if (ownsSession(active) && (current.user !== active.user || current.csrf !== active.csrf)) {
            clearAuth(active.generation)
        }
    }).catch(error => {
        if (error.status === 401 && ownsSession(active)) clearAuth(active.generation)
    }).finally(() => {
        if (probe?.promise === promise) probe = undefined
    })
    probe = {sessionId: active.sessionId, promise}
    return promise
}

export function safeReturnPath(value) {
    if (typeof value !== 'string') return '/'
    try {
        const decoded = decodeURIComponent(value)
        if (!decoded.startsWith('/') || decoded.startsWith('//') || decoded.includes('\\') ||
            /[\u0000-\u001f\u007f]/.test(decoded)) return '/'
        const url = new URL(value, location.origin)
        const normalizedPath = new URL(decoded, location.origin).pathname
        if (url.origin !== location.origin ||
            /^\/(?:login|auth\/callback|bff|api)(?:\/|$)/.test(normalizedPath)) return '/'
        return url.pathname + url.search + url.hash
    } catch {
        return '/'
    }
}

export function startBffLogin(returnTo) {
    try {
        sessionStorage.setItem(RETURN_PATH, safeReturnPath(returnTo))
    } catch {
        // 禁用存储时，直接回到 Admin 默认首页。
    }
    location.assign('/bff/login')
}

export function consumeReturnPath() {
    try {
        const path = safeReturnPath(sessionStorage.getItem(RETURN_PATH))
        sessionStorage.removeItem(RETURN_PATH)
        return path
    } catch {
        return '/'
    }
}

/** 本地退出成功后返回 IAM 原确认页地址，失败不清状态或导航。 */
export async function logout({localOnly = false} = {}) {
    const current = readSession()
    if (!current) throw new Error('AUTH_REQUIRED')
    const response = await requestSession(localOnly ? '/bff/logout?scope=local' : '/bff/logout', {method: 'POST', headers: {'X-BFF-CSRF': current.csrf}})
    if (!ownsSession(current)) throw new Error('AUTH_SUPERSEDED')
    clearAuth(current.generation)
    return localOnly ? null : response.headers?.get('X-BFF-Logout-Url')
}

clearLegacyAuthStorage()
