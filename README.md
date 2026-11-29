# 苍穹外卖增强版（Takeaway Enhanced）

面向校招的 Java 后端简历项目。基于 Spring Boot 3 实现，在苍穹外卖基础功能之上，加入并发控制、分布式锁、消息队列等差异化技术点，具备完整工程规范，是一个可深挖、可面试的项目，而非教程复刻版。

## 项目定位

- **单体完整版（v1.0）**：核心业务模块 + 专项技术增强
- **微服务版本（v2.0，可选）**：服务拆分 + Nacos + Gateway + OpenFeign

## 技术栈

- JDK 17 / Spring Boot 3.x / MyBatis-Plus
- MySQL 8 / Redis / RabbitMQ
- JWT 鉴权 / Knife4j 接口文档 / Maven Wrapper

## 差异化亮点

1. Redisson 分布式锁 + Redis 预减库存，解决下单超卖
   - Lua 原子预减 → 按 dishId 排序加锁 → DB `stock >= n` 条件更新兜底；失败自动补偿 Redis 库存
2. RabbitMQ 延迟队列，实现订单超时自动取消
   - TTL + 死信交换机；事务提交后投递；消费端按订单状态幂等；取消时归还 DB 与 Redis 库存
3. Redis 菜品缓存 + 缓存击穿防护
   - Redisson 锁串行重建 + 双重检查防击穿；空值短 TTL 缓存防穿透；TTL 随机抖动防雪崩；菜品变更主动清缓存
4. 接口幂等 + 自定义限流注解（基于 Redis + Lua）
   - `@Idempotent` 用 SETNX 占位（失败释放允许重试）；`@RateLimit` 固定窗口计数，按用户/IP 维度
5. 操作日志 AOP / 数据权限注解 / 退款流程
   - `@OperationLog` 记录操作人、参数、耗时、结果，写库失败不影响业务
   - `@RequirePermission` 声明式角色校验（支持类/方法级、多角色）
   - 退款：C 端申请 → 管理端同意（取消订单 + 归还库存）或拒绝（恢复待接单）

## 项目结构

（已按以下结构搭建，阶段 3 起逐步填充业务模块）

```
com.takeaway
├── common        # 通用返回体、异常、常量
├── config        # 配置类
├── annotation    # 自定义注解
├── interceptor   # JWT 拦截器
├── aspect        # AOP 切面
├── controller    # 控制器
├── service       # 服务接口
├── service.impl  # 服务实现
├── mapper        # MyBatis-Plus Mapper
├── entity        # 实体
├── dto           # 入参对象
├── vo            # 出参对象
├── util          # 工具类
└── task          # 定时任务
```

## 快速启动

使用 Maven Wrapper 构建与运行（本机无需预装 Maven）：

```bash
# 编译
./mvnw.cmd compile        # Windows
./mvnw compile            # Linux / macOS

# 打包（跳过测试）
./mvnw.cmd -DskipTests package

# 运行
java -jar target/takeaway-enhanced-0.1.0-SNAPSHOT.jar
```

启动后访问：

- 接口文档（Knife4j）：http://localhost:8080/doc.html
- 健康检查：http://localhost:8080/health

> 阶段 5 补充：Docker Compose 一键启动 MySQL + Redis + RabbitMQ + 应用

## 文档

- [需求清单](docs/需求清单.md)
- [项目执行计划](docs/项目执行计划.md)

## 当前状态

开发中，当前进度：**阶段 4（专项技术增强）已完成**。

- 已完成：阶段 0 立项、阶段 1 需求与数据库设计、阶段 2 基础工程骨架、阶段 3 六大核心业务模块、阶段 4 差异化技术增强
- 待完成：阶段 5 容器化与全链路联调（Docker Compose 起 MySQL/Redis/RabbitMQ，导入 `sql/schema.sql` + `data.sql` 后跑通下单全流程与 Apifox 自测、并发压测）

### 本地依赖服务

- Redis：已用于库存预减、分布式锁、缓存、限流与幂等
- RabbitMQ：延迟队列需要，未启动时应用仍可正常启动（消费者后台重试连接）
- MySQL：阶段 5 通过 Docker Compose 提供
