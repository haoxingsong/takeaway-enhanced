# 踩坑记录

记录开发过程中真实遇到并解决的问题。每条按「现象 → 原因 → 解决 → 经验」组织，既是排错手册，也是面试可展开的素材。

## 目录

- [1. RabbitMQ：guest 账号无法从容器访问](#1-rabbitmqguest-账号无法从容器访问)
- [2. 本地启动 RabbitMQ：Erlang cookie 与 epmd 端口问题](#2-本地启动-rabbitmgerlang-cookie-与-epmd-端口问题)
- [3. MySQL 未启动导致应用起不来](#3-mysql-未启动导致应用起不来)
- [4. 事务未提交就发 MQ，回滚后产生脏消息](#4-事务未提交就发-mq回滚后产生脏消息)
- [5. 分布式锁先释放、事务后提交，是否还会超卖](#5-分布式锁先释放事务后提交是否还会超卖)
- [6. MyBatis-Plus Lambda 缓存缺失：can not find lambda cache](#6-mybatis-plus-lambda-缓存缺失can-not-find-lambda-cache)
- [7. Mockito 对重载方法 verify 报「引用不明确」](#7-mockito-对重载方法-verify-报引用不明确)
- [8. PowerShell 写文件带 BOM，Java 编译报非法字符](#8-powershell-写文件带-bomjava-编译报非法字符)
- [9. Mock 受检异常：tryLock 抛 InterruptedException](#9-mock-受检异常trylock-抛-interruptedexception)
- [10. 单元测试没有事务，afterCommit 不执行](#10-单元测试没有事务aftercommit-不执行)
- [11. Docker 初始化 SQL 重复建表](#11-docker-初始化-sql-重复建表)
- [12. 导出 OpenAPI 中文乱码](#12-导出-openapi-中文乱码)
- [13. MySQL 初始化脚本只在第一次启动执行](#13-mysql-初始化脚本只在第一次启动执行)
- [14. 切面顺序不当导致未登录请求消耗幂等键](#14-切面顺序不当导致未登录请求消耗幂等键)
- [15. 限流把并发压测挡在库存之前](#15-限流把并发压测挡在库存之前)

---

## 1. RabbitMQ：guest 账号无法从容器访问

**现象**：本地一切正常；用 Docker Compose 起应用后，日志持续出现 `ACCESS_REFUSED - Login was refused using authentication mechanism PLAIN`。

**原因**：RabbitMQ 默认的 `guest` 账号只允许从 `localhost` 登录（`loopback_users` 限制）。容器网络里应用和 RabbitMQ 是两个不同的主机名，`guest` 被拒绝。

**解决**：compose 中创建自定义账号，并让应用使用同一账号：

```yaml
rabbitmq:
  environment:
    RABBITMQ_DEFAULT_USER: takeaway
    RABBITMQ_DEFAULT_PASS: takeaway123
app:
  environment:
    RABBITMQ_USERNAME: takeaway
    RABBITMQ_PASSWORD: takeaway123
```

**经验**：`guest/guest` 只是本地开发默认值，任何跨主机/跨容器场景都必须新建用户并配置权限。

## 2. 本地启动 RabbitMQ：Erlang cookie 与 epmd 端口问题

**现象**：解压 Erlang/OTP 与 RabbitMQ 后执行 `rabbitmq-server`，先报无法写入 `C:\Users\xxx\.erlang.cookie`，把 `HOMEDRIVE`/`HOMEPATH` 指向可写目录后又报 `register/listen error: econnrefused` / `nodistribution`。

**原因**：

- Erlang 需要在用户目录写入 `.erlang.cookie` 用于节点间认证，受限环境不可写；
- `epmd` 需要监听 4369 及以上端口做节点发现，被环境策略阻断。

**解决**：放弃在本机受限环境里硬启 RabbitMQ，改用 Docker 提供中间件；应用侧保持「MQ 不可用不影响启动」的容错设计，先完成代码与提交，联调延后。

**经验**：

- 消息队列不是应用启动的强依赖，消费者连不上时应后台重试，不应阻塞主流程；
- 环境问题要尽早识别「不是代码问题」，避免在基础设施上无限消耗时间。

## 3. MySQL 未启动导致应用起不来

**现象**：阶段 2 骨架完成后，本地没有 MySQL，执行 `spring-boot:run` 直接失败，Hikari 报连接超时。

**原因**：HikariCP 默认在启动时初始化连接池并校验连接，连不上就抛异常终止启动。

**解决**：配置 `spring.datasource.hikari.initialization-fail-timeout: 0`，允许连接池延迟初始化；Docker 环境则通过 MySQL 健康检查 + `depends_on` 保证顺序。

**经验**：

- 延迟初始化只适合「先跑通骨架」的过渡阶段，生产环境必须让依赖不就绪时快速失败，否则问题被推迟到第一个请求；
- 容器编排里用 `healthcheck` + `condition: service_healthy` 比 `sleep` 可靠。

## 4. 事务未提交就发 MQ，回滚后产生脏消息

**现象**：下单接口在事务方法内直接发送超时消息，如果后续写订单失败回滚，15 分钟后消费者仍会收到消息去取消一个不存在的订单。

**原因**：RabbitMQ 发送不在数据库事务内，消息发出后无法随事务回滚。

**解决**：注册事务同步器，在 `afterCommit` 里投递：

```java
if (TransactionSynchronizationManager.isSynchronizationActive()) {
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCommit() {
            orderTimeoutSender.send(orderId);
        }
    });
} else {
    // 无事务上下文（单元测试）直接投递
    orderTimeoutSender.send(orderId);
}
```

**经验**：

- 「先落库、后发消息」仍可能丢消息（提交成功但发送失败），进一步可用本地消息表 + 定时补偿；
- 消费端必须幂等：先查订单状态，已支付/已完成直接跳过。

## 5. 分布式锁先释放、事务后提交，是否还会超卖

**现象**：代码中锁在 `finally` 释放，而事务在方法返回后才提交，看起来存在「锁已释放、库存还没落库」的窗口。

**原因/分析**：这是有意设计。正确性并不依赖锁：

1. Redis Lua 预减是原子的，库存不会减成负数；
2. DB 更新带 `WHERE stock >= n`，即使 Redis 数据被改坏，DB 也不会出现负库存；
3. 锁只用于把同一菜品的并发请求串行化，降低 DB 热点行竞争。

**经验**：锁的作用是「降低冲突」而不是「保证正确」，真正的兜底要放在数据层（条件更新/唯一索引/乐观锁）。面试中这是很好的展开点。

## 6. MyBatis-Plus Lambda 缓存缺失：can not find lambda cache

**现象**：纯 Mockito 单测里执行到 `new LambdaUpdateWrapper<Dish>().set(Dish::getUpdateTime, ...)` 时抛：

```text
MybatisPlusException: can not find lambda cache for this entity [com.takeaway.entity.Dish]
```

**原因**：`LambdaUpdateWrapper` 需要把方法引用解析成列名，依赖 MyBatis-Plus 启动时写入的 `TableInfo` 元数据。纯单测没有启动 Spring/MyBatis，元数据为空。

**解决**：在 `@BeforeAll` 中手工初始化：

```java
MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
TableInfoHelper.initTableInfo(assistant, Dish.class);
TableInfoHelper.initTableInfo(assistant, Orders.class);
TableInfoHelper.initTableInfo(assistant, OrderDetail.class);
TableInfoHelper.initTableInfo(assistant, ShoppingCart.class);
```

**经验**：Mock 掉 Mapper 不等于绕开了框架的所有初始化逻辑；遇到 MP 的 Lambda API，先确认元数据是否就绪。

## 7. Mockito 对重载方法 verify 报「引用不明确」

**现象**：`verify(ordersMapper, never()).insert(any())` 编译报错「对 insert 的引用不明确」。

**原因**：MyBatis-Plus `BaseMapper` 中同时存在 `insert(T)` 与 `insert(Collection<T>)`，`any()` 无法推断类型。

**解决**：显式指定类型：`verify(ordersMapper, never()).insert(any(Orders.class))`；`updateById(any(Orders.class))` 同理。

**经验**：Mockito 的 `any()` 在重载场景要带类型参数，否则编译期就会失败。

## 8. PowerShell 写文件带 BOM，Java 编译报非法字符

**现象**：用 PowerShell 的 `Set-Content -Encoding UTF8` 生成测试类后，`mvn test` 报 `非法字符: '\ufeff'`。

**原因**：Windows PowerShell 5 的 UTF8 编码会写入 BOM，Java 编译器不识别。

**解决**：用 .NET API 写无 BOM 文件：

```powershell
$text = [System.IO.File]::ReadAllText($path)
$text = $text.TrimStart([char]0xFEFF)
[System.IO.File]::WriteAllText($path, $text, (New-Object System.Text.UTF8Encoding($false)))
```

**经验**：跨平台项目中统一 UTF-8 无 BOM；Git 的 `LF will be replaced by CRLF` 警告同样值得关注。

## 9. Mock 受检异常：tryLock 抛 InterruptedException

**现象**：`when(lock.tryLock(anyLong(), any(TimeUnit.class))).thenReturn(true)` 编译失败，提示未处理 `InterruptedException`。

**原因**：`RLock.tryLock(long, TimeUnit)` 声明了受检异常，Mockito 的 `when` 也在编译期检查。

**解决**：测试的 `@BeforeEach setUp()` 声明 `throws InterruptedException`，与生产代码保持一致。

**经验**：Mock 接口前先看清方法签名中的受检异常，不要为了省事改成 `thenAnswer` 绕过。

## 10. 单元测试没有事务，afterCommit 不执行

**现象**：单测里下单成功，但 `verify(orderTimeoutSender).send(...)` 一直失败。

**原因**：`afterCommit` 只有在 Spring 事务同步激活时才注册，纯单测没有事务上下文。

**解决**：生产代码增加降级分支——无事务同步时直接投递（见第 4 条代码），单测即可验证消息发送；生产行为不变。

**经验**：为可测性留一个语义明确的分支，比在测试里硬造事务管理器更简单；但分支理由必须写清楚，避免被误认为业务逻辑。

## 11. Docker 初始化 SQL 重复建表

**现象**：整理 `schema.sql` 时发现 `operation_log` 有两段建表语句：一段是早期字段（`operation`、`user_id`、`ip`），一段是 B1 重构后的字段（`description`、`operator_id`、`success`）。实体只与后者匹配。

**原因**：B1 改造时新增了一段，旧段未删除。虽然后面的 `DROP TABLE` 会覆盖前一段，脚本能执行，但字段定义与注释混乱，后续维护极易踩坑。

**解决**：删除旧段，重新编号表序号，保证「表清单 12 张」与实际一致。

**经验**：SQL 脚本也要像代码一样 Review；`CREATE TABLE` 重复出现是典型的合并遗留问题。

## 12. 导出 OpenAPI 中文乱码

**现象**：用 `Invoke-WebRequest` 拉取 `/v3/api-docs` 后保存为 JSON，导入查看时标题变成 `èç©¹å¤å...`。

**原因**：PowerShell 5 的 `Invoke-WebRequest` 对未声明字符集的响应按 ISO-8859-1 解码，中文被破坏后再以 UTF-8 写出。

**解决**：直接用 `curl.exe -o docs/openapi.json http://localhost:8080/v3/api-docs` 保存原始字节，或用 `-OutFile` 让 PowerShell 落盘而不经过字符串解码。

**经验**：处理 JSON/文档等文本资源时，优先「字节流转发」，不要先解码成字符串再写回。

## 13. MySQL 初始化脚本只在第一次启动执行

**现象**：修改 `schema.sql` 后重启 compose，表结构没有变化。

**原因**：官方 MySQL 镜像只在数据目录为空时执行 `/docker-entrypoint-initdb.d` 下的脚本；已有数据卷会跳过。

**解决**：开发阶段需要重置时执行 `docker compose down -v` 清空数据卷后重新 `up`。

**经验**：初始化脚本适合「从零拉起」；已运行环境的表结构变更应使用迁移工具（Flyway/Liquibase）或手工 SQL。

## 14. 切面顺序不当导致未登录请求消耗幂等键

**现象**：设计切面时发现，如果幂等切面先于权限切面执行，未登录/无权限请求也会写入幂等占位，导致用户登录后短时间内无法提交。

**原因**：多个 `@Around` 切面默认顺序不确定，先执行的切面会拦截所有请求。

**解决**：显式指定顺序：

```java
@Order(0) // 权限
@Order(1) // 限流
@Order(2) // 幂等
@Order(3) // 操作日志
```

**经验**：切面顺序是隐式契约，必须显式声明并写入文档；「先鉴权、再限流、后幂等」符合请求成本递增的顺序。

## 15. 限流把并发压测挡在库存之前

**现象**：做 20 并发下单压测时，大部分请求返回 429，而不是预期的「库存不足」。

**原因**：下单接口配置了 5 次/10 秒的用户级限流，限流切面先于库存逻辑执行。

**解决**：压测时临时调大 `@RateLimit` 的 `limit`，或分多批（每批 ≤5 次、间隔 11 秒）发送；同时保证每次请求的 `remark` 不同，避免被幂等拦截。

**经验**：压测要逐层验证，先确认限流/幂等这些前置保护的行为，再观察库存与 DB 结果，否则会把「保护生效」误判为「功能异常」。
