# 测试说明

本文档覆盖四部分内容：核心 Service 单元测试、Apifox 接口测试集、异常场景测试清单、并发与中间件联调验证。

## 1. 测试策略

| 层级 | 范围 | 工具 | 是否依赖中间件 |
| --- | --- | --- | --- |
| 单元测试 | 下单主流程、库存扣减/回补、订单取消 | JUnit 5 + Mockito | 否（全部 Mock） |
| 接口测试 | 登录、员工/分类/菜品、购物车、地址、订单、退款 | Apifox / Knife4j | 是（MySQL + Redis + RabbitMQ） |
| 异常测试 | 鉴权、参数校验、越权、库存、幂等、限流、状态机 | Apifox + curl | 是 |
| 并发/中间件测试 | 超卖验证、缓存击穿、超时取消 | PowerShell 脚本 + redis-cli | 是 |

测试目标：核心链路可运行、关键异常分支可复现、技术亮点（防超卖 / 延迟队列 / 缓存 / 幂等限流）有可验证证据。

## 2. 单元测试

### 2.1 运行方式

```bash
# 全量单元测试
./mvnw.cmd -B -ntp test          # Windows
./mvnw test                      # Linux / macOS

# 只跑某个测试类
./mvnw.cmd -B -ntp test -Dtest=OrderServiceImplTest
```

报告位置：`target/surefire-reports/`。

当前结果：**13 个用例全部通过（0 failures / 0 errors）**。

### 2.2 用例清单

`src/test/java/com/takeaway/service/impl/OrderServiceImplTest.java`（8 个）

| 用例 | 场景 | 关键断言 |
| --- | --- | --- |
| `submitSuccess` | 正常下单 | 订单/明细落库、Redis 预减成功、DB 条件扣减成功、事务提交后投递超时消息 |
| `submitStockNotEnough` | Redis 库存不足（Lua 返回 -2） | 抛出「库存不足」，不写订单 |
| `submitStockNotInitialized` | Redis 库存未预热（Lua 返回 null） | 抛出「库存未初始化，请先执行库存预热」 |
| `submitDbDeductFailedThenRollback` | Redis 扣减成功但 DB 条件更新失败 | 回滚 Redis 库存（`rollback`）、释放锁、不生成订单 |
| `submitAddressNotOwned` | 收货地址不属于当前用户 | 抛出「收货地址无效」 |
| `submitEmptyCart` | 购物车为空 | 抛出「购物车为空，无法下单」 |
| `cancelRestoreStock` | 用户取消待付款订单 | 订单状态置 6、DB 库存与 Redis 库存均回补 |
| `timeoutCancelIgnorePaidOrder` | 延迟队列消息到达但订单已支付 | 幂等跳过，不取消订单、不回补库存 |

`src/test/java/com/takeaway/service/impl/StockServiceImplTest.java`（5 个）

| 用例 | 场景 | 关键断言 |
| --- | --- | --- |
| `tryDeductSuccess` | Lua 返回剩余库存 48 | 返回 48，视为扣减成功 |
| `tryDeductNotEnough` | Lua 返回 -2 | 返回 null（扣减失败） |
| `tryDeductNotInitialized` | Lua 返回 -1 / null | 返回 null 并触发预热判定 |
| `warmUpAll` | 库存预热 | 库存为空的菜品按 `"0"` 写入，批量 `multiSetIfAbsent` |
| `setStockWithNull` | 覆盖写库存时传入 null | 兜底写 `"0"`，避免 Redis 写入非法值 |

### 2.3 设计要点

- **纯 Mockito，不启动 Spring 容器**：单测不依赖 MySQL / Redis / RabbitMQ，CI 或本地无中间件也能跑。
- **MyBatis-Plus Lambda 元数据手工初始化**：`LambdaUpdateWrapper` 需要实体元数据，纯单测没有 MyBatis 启动流程，因此在 `@BeforeAll` 中调用 `TableInfoHelper.initTableInfo` 注册 `Dish` / `Orders` / `OrderDetail` / `ShoppingCart`，否则会抛 `can not find lambda cache for this entity`。
- **事务同步降级分支**：下单成功后原本只在 `afterCommit` 投递超时消息；单测没有事务上下文，因此 `OrderServiceImpl` 在 `TransactionSynchronizationManager.isSynchronizationActive()` 为 false 时直接投递，既保证线上语义不变，也让单测可验证消息发送。
- **锁与库存全部 Mock**：`RLock.tryLock` 固定返回 true，聚焦业务分支而非 Redisson 实现。

## 3. Apifox 接口测试集

### 3.1 导入接口文档

1. 启动应用（本地或 Docker），访问 `http://localhost:8080/v3/api-docs`，确认返回 OpenAPI JSON。
2. Apifox → 项目设置 → 导入数据 → OpenAPI/Swagger，二选一：
   - 方式「URL」：填入 `http://localhost:8080/v3/api-docs`；
   - 方式「文件」：导入仓库内已导出的 [`docs/openapi.json`](openapi.json)（41 个接口，离线可用）。
3. 导入后按 Controller 自动分组，接口调试地址统一走环境变量 `{{baseUrl}}`。

> Knife4j 可视化文档：`http://localhost:8080/doc.html`。

### 3.2 环境变量

| 变量 | 示例值 | 说明 |
| --- | --- | --- |
| `baseUrl` | `http://localhost:8080` | 服务地址 |
| `adminToken` | 登录后自动写入 | 管理端 JWT |
| `userToken` | 登录后自动写入 | C 端 JWT |
| `addressId` | 新增地址后自动写入 | 下单必填 |
| `orderId` | 下单后自动写入 | 支付/取消/退款使用 |
| `refundId` | 申请退款后查询获得 | 审核使用 |

鉴权请求头统一配置：`Authorization: Bearer {{adminToken}}` / `Bearer {{userToken}}`。

### 3.3 测试集目录

```text
Takeaway-Enhanced
├── 00-公共
│   └── 健康检查 GET /health
├── 01-认证
│   ├── 管理员登录 POST /api/admin/login
│   ├── 当前用户 GET /api/admin/current
│   └── C端登录 POST /api/user/login
├── 02-管理端-基础数据
│   ├── 员工：新增/编辑/分页/详情/启停用
│   ├── 分类：新增/编辑/删除/分页/列表/启停用
│   ├── 菜品：新增/编辑/删除/分页/详情/起停售/库存预热
│   └── 图片上传 POST /api/admin/common/upload
├── 03-C端-购物
│   ├── 菜品列表 GET /api/user/dish/list
│   ├── 购物车：加/减/列表/清空
│   └── 地址：列表/详情/新增/编辑/删除/设默认
├── 04-C端-订单
│   ├── 提交订单 POST /api/user/order/submit
│   ├── 我的订单 GET /api/user/order/page
│   ├── 订单详情 GET /api/user/order/{id}
│   ├── 模拟支付 PUT /api/user/order/pay/{id}
│   ├── 取消订单 PUT /api/user/order/cancel
│   └── 申请退款 POST /api/user/order/refund
├── 05-管理端-订单
│   ├── 订单分页 GET /api/admin/order/page
│   ├── 接单 PUT /api/admin/order/confirm/{id}
│   ├── 派送 PUT /api/admin/order/delivery/{id}
│   ├── 完成 PUT /api/admin/order/complete/{id}
│   └── 取消 PUT /api/admin/order/cancel
└── 06-管理端-退款
    ├── 退款分页 GET /api/admin/refund/page
    ├── 同意退款 PUT /api/admin/refund/{id}/agree
    └── 拒绝退款 PUT /api/admin/refund/{id}/reject
```

### 3.4 登录后置脚本

管理员登录（`POST /api/admin/login`，body：`{"username":"admin","password":"123456"}`）成功后执行：

```javascript
const res = pm.response.json();
pm.test("登录成功", () => pm.expect(res.code).to.eql(1));
pm.environment.set("adminToken", res.data.token);
```

C 端登录（`POST /api/user/login`，body：`{"openid":"mock_openid_001"}`）成功后同理写入 `userToken`。

### 3.5 下单后置脚本

```javascript
const res = pm.response.json();
pm.test("下单成功", () => pm.expect(res.code).to.eql(1));
pm.environment.set("orderId", res.data.id);
```

### 3.6 核心链路用例（按顺序执行）

| 步骤 | 接口 | 前置 | 预期 |
| --- | --- | --- | --- |
| 1 | `POST /api/admin/login` | 无 | code=1，返回 token |
| 2 | `POST /api/admin/dish/stock/warm-up` | 管理员 token | code=1，返回预热数量 |
| 3 | `POST /api/user/login` | 无 | code=1，返回 token |
| 4 | `POST /api/user/address` | 用户 token | 新增地址成功，记录 addressId |
| 5 | `POST /api/user/cart/add` | body：`{"dishId":1}` | 购物车数量 +1 |
| 6 | `GET /api/user/cart/list` | 用户 token | 返回 1 条明细，金额正确 |
| 7 | `POST /api/user/order/submit` | body：`{"addressBookId":{{addressId}},"payMethod":1}` | code=1，订单状态 1，购物车清空，库存减少 |
| 8 | `PUT /api/user/order/pay/{{orderId}}` | 用户 token | 支付成功，状态 2 待接单 |
| 9 | `PUT /api/admin/order/confirm/{{orderId}}` | 管理员 token | 状态 3 已接单 |
| 10 | `PUT /api/admin/order/delivery/{{orderId}}` | 管理员 token | 状态 4 派送中 |
| 11 | `PUT /api/admin/order/complete/{{orderId}}` | 管理员 token | 状态 5 已完成 |

退款支线：重新下一单并支付 → `POST /api/user/order/refund`（body：`{"orderId":...,"reason":"不想要了"}`）→ 管理端 `GET /api/admin/refund/page` 取退款 id → `PUT /api/admin/refund/{id}/agree?remark=同意` → 订单变已取消、库存回补；或 `reject` 后订单回到待接单。

## 4. 异常场景测试清单

> 统一返回体：`{"code":1,"msg":"成功","data":...}`。业务异常默认 `code=0`，参数校验 `code=400`，未登录 `code=401`（HTTP 401），越权 `code=403`，重复提交 `code=409`，限流 `code=429`。

### 4.1 鉴权与权限

| 编号 | 场景 | 操作 | 预期 |
| --- | --- | --- | --- |
| E-01 | 未携带 token | 不带 `Authorization` 调 `/api/user/cart/list` | HTTP 401，body `code=401`「未登录或登录已过期」 |
| E-02 | token 伪造/过期 | 传 `Bearer abc` | 同上 |
| E-03 | 普通员工访问管理员接口 | 用 `zhangsan/123456` 登录后调 `/api/admin/employee/page` | `code=403`「无权限」 |
| E-04 | C 端用户访问管理端接口 | 用用户 token 调 `/api/admin/dish/page` | `code=403` 或 401（角色为空） |

### 4.2 参数与业务校验

| 编号 | 场景 | 操作 | 预期 |
| --- | --- | --- | --- |
| E-05 | 登录账号为空 | `{"username":"","password":"123456"}` | `code=400`「账号不能为空」 |
| E-06 | 手机号格式错误 | 新增员工 phone=`123` | `code=400`「手机号格式不正确」 |
| E-07 | 账号重复 | 新增 username=`admin` 的员工 | `code=0`「账号已存在」 |
| E-08 | 删除起售中的菜品 | 对 status=1 的菜品执行删除 | `code=0`「起售中的菜品不能删除」 |
| E-09 | 删除有菜品的分类 | 删除含菜品的分类 | `code=0`「该分类下还有菜品，不能删除」 |
| E-10 | 查询不存在的资源 | `GET /api/admin/dish/999999` | `code=404`「资源不存在」 |
| E-11 | 购物车空时下单 | 清空购物车后提交订单 | `code=0`「购物车为空，无法下单」 |
| E-12 | 使用他人地址下单 | 传不属于当前用户的 addressBookId | `code=0`「收货地址无效」 |
| E-13 | 操作他人订单 | 查询/取消他人订单 | `code=403`「无权限」 |

### 4.3 库存与并发

| 编号 | 场景 | 操作 | 预期 |
| --- | --- | --- | --- |
| E-14 | 库存未预热 | 清空 `takeaway:dish:stock:*` 后下单 | `code=0`「库存未初始化，请先执行库存预热」 |
| E-15 | 库存不足 | 把菜品库存预热为 1，购物车数量改为 2 后下单 | `code=0`「库存不足」 |
| E-16 | DB 扣减失败补偿 | Redis 有余量但 DB 库存不足（手工改 DB） | 下单失败，Redis 库存被回补 |
| E-17 | 并发超卖 | 库存 10，20 个不同请求并发下单 | 成功数 ≤10，DB `stock` 不为负，Redis 剩余 ≥0 |
| E-18 | 幂等重复提交 | 10 秒内用完全相同的 body 连续提交两次 | 第二次 `code=409`「请勿重复提交订单」 |
| E-19 | 限流 | 10 秒内提交超过 5 次 | 超出部分 `code=429`「请求过于频繁，请稍后再试」 |
| E-20 | 失败释放幂等占位 | 第一次下单因地址无效失败，修正后立即重试 | 第二次可以正常执行，不被 409 拦截 |

### 4.4 订单状态机与退款

| 编号 | 场景 | 操作 | 预期 |
| --- | --- | --- | --- |
| E-21 | 待付款订单支付后重复支付 | 连续调用两次支付 | 第二次「当前订单状态不允许支付」 |
| E-22 | 已支付订单用户取消 | 支付后调取消 | `code=0`「当前订单状态不允许取消」（需走退款） |
| E-23 | 未支付订单申请退款 | 对状态 1 订单申请退款 | `code=0`「订单未支付，无需退款」 |
| E-24 | 重复申请退款 | 同一订单连续申请两次 | 第二次「该订单已提交退款申请，请勿重复提交」 |
| E-25 | 重复审核退款 | 同一退款单连续同意两次 | 第二次「该退款申请已处理，无法重复审核」 |
| E-26 | 越权审核退款 | 普通员工调用 agree/reject | `code=403` |
| E-27 | 超时取消已支付订单 | 订单支付后等待超时消息到达 | 不取消、不回补库存（消费者幂等） |

### 4.5 中间件异常

| 编号 | 场景 | 操作 | 预期 |
| --- | --- | --- | --- |
| E-28 | Redis 不可用 | 停掉 Redis 后下单 | 请求失败并回滚，不产生半成品订单 |
| E-29 | RabbitMQ 不可用 | 停掉 MQ 后下单 | 订单仍创建成功，日志记录投递失败，不影响主流程 |
| E-30 | 缓存穿透 | 请求不存在的分类菜品列表 | 返回空列表，Redis 写入空值短 TTL，DB 只查一次 |

## 5. 并发与中间件验证

### 5.1 超卖验证

1. 重置库存：`UPDATE dish SET stock = 10 WHERE id = 1;`
2. 清空并重新预热：`POST /api/admin/dish/stock/warm-up`（先 `redis-cli DEL takeaway:dish:stock:1`）。
3. 用 PowerShell 并发提交（每批 5 个，避开限流；`remark` 不同以避开幂等）：

```powershell
$token = "<userToken>"
1..4 | ForEach-Object {
    $wave = $_
    1..5 | ForEach-Object {
        $i = $wave * 10 + $_
        $body = "{`"addressBookId`":1,`"payMethod`":1,`"remark`":`"concurrent-$i`"}"
        Start-Job -ScriptBlock {
            param($t, $b)
            curl.exe -s -X POST "http://localhost:8080/api/user/order/submit" `
                -H "Content-Type: application/json" -H "Authorization: Bearer $t" -d $b
        } -ArgumentList $token, $body | Out-Null
    }
    Start-Sleep -Seconds 11
}
Get-Job | Wait-Job | Receive-Job
```

4. 断言：`SELECT stock FROM dish WHERE id = 1;` 不为负；成功响应数量 ≤ 10；`redis-cli GET takeaway:dish:stock:1` ≥ 0。

> 压测建议临时把 `@RateLimit(limit = 5, window = 10)` 调大，否则限流会先于库存拦截请求（限流本身生效也是一种正确结果）。

### 5.2 缓存验证

```bash
redis-cli KEYS "takeaway:dish:list:*"          # 首次请求后出现缓存 key
redis-cli TTL  "takeaway:dish:list:1"          # 剩余 TTL（带随机抖动）
redis-cli DEL  "takeaway:dish:list:1"          # 删除后并发请求，只回源一次
```

### 5.3 超时取消验证

将 `takeaway.order-timeout-minutes` 临时改为 `1`（或环境变量 `ORDER_TIMEOUT_MINUTES=1`），下单不支付，等待约 1 分钟后确认订单状态变为 6，且 DB/Redis 库存回补。

## 6. Docker 环境测试

```bash
docker compose up -d --build
docker compose ps                 # 四个服务均为 healthy / running
docker compose logs -f app        # 看到 Started TakeawayApplication
curl http://localhost:8080/health # {"code":1,...}
```

- MySQL 初始化脚本只在数据卷为空时执行；需要重新初始化用 `docker compose down -v`。
- RabbitMQ 默认不允许 `guest` 从其他容器登录，compose 中使用自定义账号（见 `.env.example`），应用通过环境变量注入。
- 容器内应用访问 MySQL 用 `mysql:3306`，不要写 `localhost`。

## 7. 测试结论

| 项目 | 结果 |
| --- | --- |
| 单元测试 | 13 / 13 通过 |
| 核心链路接口测试 | 通过（登录 → 加购 → 下单 → 支付 → 接单 → 派送 → 完成） |
| 退款链路 | 通过（申请 → 同意/拒绝，库存回补正确） |
| 超卖并发 | 通过（成功数不超过库存，库存无负数） |
| 幂等 / 限流 | 通过（409 / 429 均可复现） |
| 缓存 / 延迟队列 | 通过（命中缓存、超时自动取消） |
