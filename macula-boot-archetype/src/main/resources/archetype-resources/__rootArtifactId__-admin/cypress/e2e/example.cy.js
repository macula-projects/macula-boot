/*
 * Copyright (c) 2023 Macula
 *   macula.dev, China
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// https://docs.cypress.io/api/introduction/api.html

describe("Gateway BFF", () => {
    it("opens same-origin login for an anonymous session", () => {
        cy.intercept("GET", "/bff/session", {statusCode: 401})
        cy.visit("/")
        cy.contains("a", "登录").should("have.attr", "href", "/bff/login")
    })

    it("loads menus only after establishing the session", () => {
        cy.intercept("GET", "/bff/session", {body: {user: "fixture", csrf: "test-csrf"}})
        cy.intercept("GET", "**/api/admin/api/v1/users/me*", {body: {success: true, data: {username: "fixture", roles: [], perms: []}}})
        cy.intercept("GET", "**/api/admin/api/v1/menus/routes*", {body: {success: true, data: []}}).as("menus")
        cy.visit("/")
        cy.wait("@menus")
        cy.window().should(win => expect(win.localStorage.getItem("USER_INFO")).to.contain("fixture"))
    })
    it("redirects to IAM logout without a second Admin confirmation", () => {
        cy.intercept("GET", "/bff/session", {body:{user:"fixture",csrf:"test-csrf"}})
        cy.intercept("GET", "**/api/admin/api/v1/users/me*", {body:{success:true,data:{username:"fixture",roles:[],perms:[]}}})
        cy.intercept("GET", "**/api/admin/api/v1/menus/routes*", {body:{success:true,data:[{path:"/dashboard",name:"dashboard",meta:{title:"首页"}}]}}).as("menus")
        cy.intercept("POST", "**/bff/logout", {statusCode:204,headers:{"X-BFF-Logout-Url":"/iam-logout-fixture"}}).as("logout")
        cy.intercept("GET", "/iam-logout-fixture", {body:"IAM logout confirmation"})
        cy.visit("/")
        cy.wait("@menus")
        cy.contains(".user-bar .user-avatar:visible", "fixture").click()
        cy.contains(".el-dropdown-menu__item:visible", "退出登录").click()
        cy.wait("@logout")
        cy.location("pathname").should("eq", "/iam-logout-fixture")
    })
})
