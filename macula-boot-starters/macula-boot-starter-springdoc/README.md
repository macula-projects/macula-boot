## 概述

该模块是基于 [SpringDoc](https://springdoc.org/) 3.x 的 OpenAPI V3 规范 API 接口文档生成工具，兼容 Spring Boot 4。

## 组件坐标

```xml

<dependency>
    <groupId>dev.macula.boot</groupId>
    <artifactId>macula-boot-starter-springdoc</artifactId>
    <version>${macula.version}</version>
</dependency>
```

## 使用配置

无自有配置前缀；生产环境按需关闭文档入口或限制访问。

| 属性 | 默认值 | 说明 |
| --- | --- | --- |
| `macula.security.management.enabled` | `false` | 启用独立管理认证及 OpenAPI 管理端点模式 |
| `springdoc.api-docs.enabled` | 管理模式为 `true` | 可关闭 OpenAPI |
| `springdoc.swagger-ui.enabled` | `false` | 仅在独立管理端口启用 |
| `springdoc.packages-to-scan` | 未设置 | 限定扫描包 |
| `springdoc.paths-to-match` | 未设置 | 限定文档接口路径 |

Springdoc Starter 直接引入 Actuator。服务可通过 Security Starter 或应用自身声明的 `managementSecurityFilterChain` 提供独立管理安全链。未开启管理认证时，历史文档开关即使为 `true` 也不会在业务端口注册映射。管理模式强制使用 Springdoc 原生 `springdoc.use-management-port=true`，生产部署不开放 Swagger UI。管理模式要求独立正数端口和专用凭据，默认使用内网 HTTP。仅向受信服务开放管理端口。需要 HTTPS 时配置 `management.server.ssl.enabled=true` 和证书。

```yaml
management:
  server:
    port: 19091
    ssl:
      enabled: true
      key-store: ${MANAGEMENT_KEY_STORE}
      key-store-password: ${MANAGEMENT_KEY_STORE_PASSWORD}
  endpoints:
    web:
      base-path: /actuator
      exposure:
        include: health,openapi
  endpoint:
    health:
      show-details: never
      show-components: never
macula:
  security:
    management:
      enabled: true
```

通过 `MACULA_SECURITY_MANAGEMENT_USERNAME` 与 `MACULA_SECURITY_MANAGEMENT_PASSWORD` 注入统一管理凭据。默认管理文档路径为 `/actuator/openapi`。设置 `management.server.base-path` 或改变 Actuator web base path 时，同步修改内部消费者和部署探针。容器中将管理端口保留在内部网络，限制源工作负载并保留管理身份认证。调用方信任部署证书的签发链并校验主机名。需继续采集指标时，明确配置 Actuator exposure 和统一管理身份，参见 [Security Starter](../macula-boot-starter-security/README.md)。

本地开发也使用管理端口。如需 Swagger UI，设置 `springdoc.swagger-ui.enabled=true` 并将 `swagger-ui` 加入 `management.endpoints.web.exposure.include`，保留 `openapi`。使用管理账号访问 `/actuator/swagger-ui`。业务端口始终关闭文档。

### 示例

```java
/**
 * 部门控制器
 *
 * @author haoxr
 * @since 2020/11/6
 */
@Tag(name = "部门接口", description = "部门接口")
@RestController
@RequestMapping("/api/v1/dept")
@RequiredArgsConstructor
public class SysDeptController {

    private final SysDeptService deptService;

    @Operation(summary = "获取部门列表")
    @GetMapping
    public List<DeptVO> listDepartments(DeptQuery queryParams) {
        List<DeptVO> list = deptService.listDepartments(queryParams);
        return list;
    }

    @Operation(summary = "获取部门下拉选项")
    @GetMapping("/options")
    public List<Option> listDeptOptions() {
        List<Option> list = deptService.listDeptOptions();
        return list;
    }

    @Operation(summary = "获取部门详情")
    @Parameter(name = "部门ID")
    @GetMapping("/{deptId}/form")
    public DeptForm getDeptForm(@PathVariable Long deptId) {
        DeptForm deptForm = deptService.getDeptForm(deptId);
        return deptForm;
    }

    @Operation(summary = "新增部门")
    @AuditLog(title = "新增部门")
    @PostMapping
    public Long saveDept(@Valid @RequestBody DeptForm formData) {
        Long id = deptService.saveDept(formData);
        return id;
    }

    @Operation(summary = "修改部门")
    @AuditLog(title = "修改部门")
    @PutMapping(value = "/{deptId}")
    public Long updateDept(@PathVariable Long deptId, @Valid @RequestBody DeptForm formData) {
        deptId = deptService.updateDept(deptId, formData);
        return deptId;
    }

    @Operation(summary = "删除部门")
    @AuditLog(title = "删除部门")
    @Parameter(name = "部门ID，多个以英文逗号(,)分割")
    @DeleteMapping("/{ids}")
    public boolean deleteDepartments(@PathVariable("ids") String ids) {
        boolean result = deptService.deleteByIds(ids);
        return result;
    }
}


@Schema(description = "部门表单对象")
@Data
public class DeptForm {

    @Schema(description = "部门名称")
    private String name;

    @Schema(description = "父部门ID")
    @NotNull(message = "父部门ID不能为空")
    private Long parentId;

    @Schema(description = "状态")
    private Integer status;

    @Schema(description = "排序")
    private Integer sort;
}
```

## 依赖引入

```xml
<dependencies>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-actuator</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springdoc</groupId>
        <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
</dependencies>
```

## 版权说明

- springdoc：https://github.com/springdoc/springdoc-openapi/blob/master/LICENSE
