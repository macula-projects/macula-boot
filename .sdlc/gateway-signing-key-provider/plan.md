# Gateway JWT 签名密钥加载

Status: accepted

工程师确认移除 Starter 自带的 JKS，将 Gateway 的下游 JWT 签名材料通过可替换的 SigningKeyProvider 注入。
保留已有配置键、JKS/PKCS12、独立条目密码、JWKSource 和 JwtEncoder 覆盖入口。
默认提供者只读取显式配置的 file/classpath 资源，配置缺失或无效时拒绝启动。
Cloud Gateway 使用独立于 IAM 的本地演示密钥。Cloud Gateway、Boot 示例和脚手架只在 local/docker
启用各应用自己的演示配置。共享环境配置独立密钥。

验证缺失/错误配置、RSA 签发和 JWKS 验签、覆盖 Bean、演示环境限定及 Starter 打包内容。
