# 苍穹外卖增强版（Takeaway Enhanced）

面向校招的 Java 后端简历项目。以「苍穹外卖」业务为底座，用 Spring Boot 3 从零实现完整单体应用，并在其上补齐**高并发下单、订单超时关闭、缓存击穿、接口幂等与限流**等真实工程问题，配套单元测试、Docker 一键部署与完整开发文档。

> 不是教程复刻：核心方案、异常分支、踩坑过程都可讲清楚，代码按模块分支持续演进，提交历史可追溯。

## 项目亮点

1. **下单防超卖：Redis Lua 预减 + Redisson 锁 + DB 条件更新三层兜底**
   - Lua 原子预减拦截无效请求；多菜品按 `dishId` 升序加锁避免死锁；DB `stock = stock - n WHERE stock >= n` 兜底，Redis 数据异常也不会超卖；失败自动补偿 Redis 库存。
2. **订单超时自动取消：RabbitMQ TTL + 死信交换机延迟队列**
   - 事务提交后投递，避免回滚订单产生脏消息；消费端按订单状态幂等，已支付订单直接跳过；取消时同步归还 DB 与 Redis 库存。
3. **菜品缓存：互斥锁重建 + 双重检查 + 空值/随机 TTL**
   - Redisson 锁串行重建防击穿；空值短 TTL 防穿透；过期时间随机抖动防雪崩；菜品变更主动删缓存。
4. **接口幂等 + 限流：自定义注解 + AOP + Redis Lua**
   - `@Idempotent` 用 SETNX 占位，业务失败释放占位允许重试；`@RateLimit` 固定窗口计数，已登录按用户、未登录按 IP 限流。
5. **工程化增强：操作日志 / 数据权限 / 退款流程**
   - `@OperationLog` 异步落库记录操作人、参数、耗时与异常，写库失败不影响业务；`@RequirePermission` 声明式角色校验；退款支持申请、同意（取消订单 + 归还库存）、拒绝（恢复待接单）。
6. **可验证：13 个单元测试 + 41 个接口的 OpenAPI 文档 + Docker 一键启动**
   - 单元测试纯 Mockito，不依赖中间件；Apifox 测试集与异常场景清单齐全（见 [docs/test.md](docs/test.md)）。

## 系统架构

```mermaid
flowchart LR
    subgraph Client["客户端"]
        A["管理端 / C 端"]
    end

    subgraph App["Spring Boot 3 单体应用"]
        direction TB
        IC["JWT 拦截器<br/>UserContext"]
        C["Controller 层"]
        AP["AOP 切面<br/>权限 / 限流 / 幂等 / 操作日志"]
        S["Service 层<br/>事务边界"]
        M["MyBatis-Plus Mapper"]
        IC --> C --> AP --> S --> M
    end

    A -->|"HTTP + Bearer Token"| IC

    M --> DB[("MySQL 8<br/>12 张业务表")]
    S --> R[("Redis<br/>缓存 / 库存 / 分布式锁 / 限流")]
    S -->|"超时消息（TTL + DLX）"| MQ[["RabbitMQ<br/>延迟队列"]]
    MQ -->|"消费超时消息"| S

    S -->|"图片上传"| FS["本地 ./upload 目录"]
```

### 下单主流程

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户
    participant C as OrderController
    participant A as RateLimit/Idempotent 切面
    participant S as OrderService
    participant R as Redis
    participant D as MySQL
    participant Q as RabbitMQ

    U->>C: POST /api/user/order/submit
    C->>A: 限流（5 次 / 10 秒）
    A->>R: Lua 固定窗口计数
    A->>A: 幂等 SETNX 占位
    A->>S: 校验地址 / 购物车 / 菜品状态
    S->>R: Lua 原子预减库存
    S->>R: Redisson 按 dishId 升序加锁
    S->>D: stock = stock - n WHERE stock >= n
    S->>D: 写订单 + 明细，清空购物车
    S-->>Q: 事务提交后投递超时消息（TTL 15min）
    S-->>U: 返回订单号与金额

    Note over Q,S: 15 分钟未支付 → 死信队列 → 消费端幂等取消并归还库存
```

## 技术栈

| 分类 | 选型 |
| --- | --- |
| 语言 / 运行时 | JDK 17 |
| 框架 | Spring Boot 3.3.5、Spring MVC、Spring AOP、Bean Validation |
| 持久层 | MyBatis-Plus 3.5.7（雪花 ID）、MySQL 8 |
| 缓存 / 并发 | Redis、Redisson 3.27.2、Lua 脚本 |
| 消息队列 | RabbitMQ（TTL + 死信交换机） |
| 鉴权 | JWT（jjwt 0.11.5）+ 自定义拦截器 + ThreadLocal 用户上下文 |
| 接口文档 | Knife4j 4.4.0（OpenAPI 3） |
| 测试 | JUnit 5 + Mockito |
| 部署 | Docker 多阶段构建 + Docker Compose |
| 构建 | Maven Wrapper（本机无需预装 Maven） |

## 数据库设计

共 12 张表：

| 分组 | 表 |
| --- | --- |
| 管理端 | `employee`、`category`、`dish`、`dish_flavor` |
| C 端 | `user`、`address_book`、`shopping_cart`、`orders`、`order_detail` |
| 增强 | `operation_log`、`refund_record`、`favorite` |

建表与初始化数据见 [sql/schema.sql](sql/schema.sql)、[sql/data.sql](sql/data.sql)；ER 图见 [docs/db/er.mmd](docs/db/er.mmd)。

## 项目结构

```text
com.takeaway
├── annotation    # @RateLimit / @Idempotent / @OperationLog / @RequirePermission
├── aspect        # 四个切面，按 @Order 控制执行顺序
├── common        # 统一返回体、异常、常量、用户上下文
├── config        # MyBatis-Plus、Redisson、RabbitMQ、WebMvc、Knife4j
├── controller    # 管理端与 C 端接口
├── dto / vo      # 入参与出参
├── entity        # 数据库实体
├── interceptor   # JWT 登录拦截器
├── mapper        # MyBatis-Plus Mapper
├── mq            # 超时消息发送者与消费者
├── service       # 业务接口
├── service.impl  # 业务实现（事务、库存、状态机）
├── task          # 定时任务
└── util          # JWT 等工具类
```

## 快速启动

### 方式一：Docker Compose（推荐）

前置：安装 Docker Desktop（含 Compose v2）。Windows 11 家庭版可先运行 `scripts\install-docker.ps1` 安装 WSL2 + Docker Desktop。

```bash
# 一键构建并启动 MySQL + Redis + RabbitMQ + 应用
docker compose up -d --build

# 查看状态（等待四个服务 healthy）
docker compose ps

# 查看应用日志
docker compose logs -f app
```

Windows 也可直接使用项目脚本（自动启动 Docker、生成 .env、等待健康检查）：

```powershell
# 启动
powershell -ExecutionPolicy Bypass -File .\scripts\start.ps1

# 查看日志 / 停止
powershell -ExecutionPolicy Bypass -File .\scripts\logs.ps1
powershell -ExecutionPolicy Bypass -File .\scripts\stop.ps1
```

启动完成后：

| 服务 | 地址 | 账号 |
| --- | --- | --- |
| 应用 | http://localhost:8080 | - |
| 接口文档 | http://localhost:8080/doc.html | - |
| 健康检查 | http://localhost:8080/health | - |
| RabbitMQ 管理台 | http://localhost:15672 | `takeaway` / `takeaway123` |
| MySQL | `localhost:3307` | `root` / `root` |
| Redis | `localhost:6379` | 无密码 |

初始化账号：管理员 `admin / 123456`，普通员工 `zhangsan / 123456`，C 端用户 openid `mock_openid_001`。

> 数据库初始化脚本只在数据卷为空时执行；需要重置数据请执行 `docker compose down -v` 后重新启动。
> 自定义密码等配置：复制 [.env.example](.env.example) 为 `.env` 后修改。

### 方式二：本地启动

1. 启动 MySQL，导入 `sql/schema.sql` 与 `sql/data.sql`；
2. 启动 Redis（默认 `localhost:6379`）与 RabbitMQ（默认 `localhost:5672`，guest/guest）；
3. 启动应用：

```bash
./mvnw.cmd spring-boot:run     # Windows
./mvnw spring-boot:run         # Linux / macOS

# 或打包运行
./mvnw.cmd -DskipTests package
java -jar target/takeaway-enhanced-0.1.0-SNAPSHOT.jar
```

### 常用环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `DB_HOST` / `DB_PORT` / `DB_NAME` | `localhost` / `3306` / `takeaway` | MySQL 连接 |
| `DB_USERNAME` / `DB_PASSWORD` | `root` / `root` | MySQL 账号 |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis 连接 |
| `RABBITMQ_HOST` / `RABBITMQ_PORT` | `localhost` / `5672` | RabbitMQ 连接 |
| `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` | `guest` / `guest` | RabbitMQ 账号 |
| `JWT_SECRET` / `JWT_EXPIRE` | 内置开发密钥 / `7200000` | JWT 密钥与有效期（毫秒） |
| `ORDER_TIMEOUT_MINUTES` | `15` | 订单超时取消时间（分钟） |

## 测试

```bash
./mvnw.cmd -B -ntp test    # 13 个单元测试，无需启动中间件
```

覆盖下单主流程、Redis 库存不足/未预热、DB 扣减失败补偿、地址越权、购物车为空、取消回补库存、超时消息幂等，以及库存扣减与预热。完整测试说明、Apifox 测试集与异常场景清单见 [docs/test.md](docs/test.md)。

## 文档

- [需求清单](docs/需求清单.md)
- [项目执行计划](docs/项目执行计划.md)
- [测试说明（Apifox + 异常场景）](docs/test.md)
- [开发记录](docs/开发记录.md)
- [踩坑记录](docs/pitfall.md)
- [面试自问清单](docs/interview.md)
- [OpenAPI 文档](docs/openapi.json)

## 版本与路线图

- **v1.0.0 单体完整增强版（当前）**：核心业务闭环 + A1–A4 技术增强 + B1–B3 工程化增强 + 单元测试 + Docker 部署
- **v2.0（可选）**：微服务拆分（Nacos + Gateway + OpenFeign），仅作为后续演进方向

## 说明

- 微信登录与支付为模拟实现（真实接入需要企业资质），重点在后端业务与并发方案。
- 项目仅用于学习与求职展示。
