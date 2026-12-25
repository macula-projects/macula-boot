import {describe, expect, it, vi} from "vitest"

vi.mock("@/utils/request", () => ({
    default: {
        post: vi.fn(),
        get: vi.fn()
    }
}))

import http from "@/utils/request"
import auth from "@/api/model/common/auth"
import config from "@/config"
import {commitSession, loadSession, logout, readSession} from "@/utils/adminAuthSession"

describe("Admin API", () => {
    it("loads user and menu data through the admin BFF route", async () => {
        http.get.mockResolvedValue({success: true})

        expect(auth.getUserInfo.url).toBe(`${config.API_URL}/admin/api/v1/users/me`)
        expect(auth.getRoutes.url).toBe(`${config.API_URL}/admin/api/v1/menus/routes`)

        await auth.getUserInfo.get()
        await auth.getRoutes.get()

        expect(http.get).toHaveBeenNthCalledWith(1, expect.stringMatching(/\/admin\/api\/v1\/users\/me$/))
        expect(http.get).toHaveBeenNthCalledWith(2, expect.stringMatching(/\/admin\/api\/v1\/menus\/routes$/))
    })
})

it("logs out with the CSRF value from the same-origin session", async () => {
    const fetch = vi.fn()
        .mockResolvedValueOnce(new Response(JSON.stringify({user: "fixture", csrf: "csrf-value"})))
        .mockResolvedValueOnce(new Response(null, {status: 204}))
    vi.stubGlobal("fetch", fetch)
    try {
        commitSession(await loadSession())
        await logout()
        expect(fetch).toHaveBeenLastCalledWith("/bff/logout", expect.objectContaining({
            method: "POST", credentials: "same-origin", headers: {"X-BFF-CSRF": "csrf-value"}
        }))
        expect(readSession()).toBeNull()
    } finally {
        vi.unstubAllGlobals()
    }
})

it("uses the BFF logout capability without adding an IAM frontend URL", async () => {
    const target = "http://iam.example/logout?client_id=admin"
    const assign = vi.fn()
    const fetch = vi.fn()
        .mockResolvedValueOnce(new Response(JSON.stringify({user:"fixture",csrf:"csrf-value"})))
        .mockResolvedValueOnce(new Response(null,{status:204,headers:{"X-BFF-Logout-Url":target}}))
    vi.stubGlobal("fetch",fetch)
    vi.stubGlobal("location",{origin:"http://localhost",assign})
    try {
        commitSession(await loadSession())
        expect(await logout()).toBe(target)
        expect(assign).not.toHaveBeenCalled()
        expect(readSession()).toBeNull()
    } finally {
        vi.unstubAllGlobals()
    }
})
