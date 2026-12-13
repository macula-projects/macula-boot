# Intent: Gateway 下游 JWT 签名密钥扩展（5.x）
Author: Rain Wang. Status: accepted.

## Problem
5.x Gateway 将 KeyStore 加载与 JWKSource 装配放在 JwtConfiguration 中。应用要使用其他签名密钥来源，目前需要自行提供完整的 JWKSource。

## Proposed outcome
与 main 一样，应用可提供签名密钥加载器，并继续使用 Gateway 装配的 JWKSource、JWT 编码器和 JWKS 端点。默认装配沿用 5.x 的密钥加载行为。

## Affected users and systems
5.x Gateway 应用、定制签名密钥来源的集成方，以及使用 Gateway JWKS 验签的下游服务。

## Constraints
兼容 Java 8 和现有 JwtConfiguration。保留无参构造、配置构造、macula.gateway.jwt 配置、内置 JKS 默认值，以及自定义 JWKSource 和 JwtEncoder Bean 的覆盖行为。显式配置错误时仍拒绝启动。

## Open questions
暂无。
