# CampusTrade ｜ 校园二手交易平台

面向校园线下面交的全栈项目。卖家发布闲置，买家下单预留库存，卖家接单后双方约定面交，最后由买家确认收货。平台负责订单、库存和通知，交易双方线下付款。

**Java 17 · Spring Boot 3 · Vue 3 · MySQL 8 · Redis**

[快速启动](#快速启动) · [运行与部署手册](docs/运行与部署.md) · [数据库结构](src/main/resources/schema.sql) · [测试与验收](docs/05-验收与接口.md) · [迭代记录](docs/06-迭代记录.md)

## 一辆自行车，八个人同时下单

最后一件商品被多人同时预订时，谁能买到？网络超时让同一位买家重试时，会不会再扣一次库存？这两类问题分别由库存条件更新和请求去重处理。

| 场景 | 实现 | 查看源码 |
| --- | --- | --- |
| 多人抢最后一件商品 | 事务内锁定商品，更新时同时校验上架状态、价格和库存。只有扣减成功才建单 | [ItemMapper.reserve](src/main/java/cn/campustrade/mapper/ItemMapper.java) |
| 买家重复提交 | 先锁买家记录，按买家编号和请求号查单。相同内容返回原订单，变更内容返回冲突，数据库联合唯一约束兜底 | [OrderService.place](src/main/java/cn/campustrade/order/OrderService.java) |
| 接单和取消同时发生 | 按原状态做条件更新，只有成功改变状态的事务才能写通知或归还库存 | [TradeOrderMapper.transition](src/main/java/cn/campustrade/mapper/TradeOrderMapper.java) |
| 卖家迟迟不接单 | 默认 30 分钟到期，定时任务分批读取编号，逐单复查后关闭并归还库存 | [ExpiryJob](src/main/java/cn/campustrade/order/ExpiryJob.java) |
| 热门商品频繁查询 | 详情和热门榜使用缓存，短时缓存空结果，过期时间增加随机偏移。提交事务后清理缓存，结算仍读数据库 | [MarketCache](src/main/java/cn/campustrade/catalog/MarketCache.java) |

本地隔离库实测，8 个买家争抢 1 件商品，1 次成功、7 次冲突。同一买家同时重试 8 次，最终得到同一个订单编号。可用 [并发验收脚本](scripts/smoke.py) 复现。这是特定场景下的正确性验证，未测量生产环境吞吐量。

## 功能与订单流程

| 使用者 | 主要操作 |
| --- | --- |
| 访客与注册用户 | 浏览分类、搜索商品、筛选价格、排序分页、查看详情、注册登录和修改资料 |
| 买家 | 下单、查看我买到的、取消订单、确认收货和查看通知 |
| 卖家 | 发布图片和商品、编辑、下架、查看我卖出的、接单和取消 |
| 管理员 | 管理用户和商品、查看订单、取消进行中的订单 |

```mermaid
stateDiagram-v2
    state "待接单" as PENDING
    state "待面交" as ACCEPTED
    state "已完成" as COMPLETED
    state "已取消" as CANCELLED
    state "已超时" as EXPIRED
    [*] --> PENDING : 下单预留库存
    PENDING --> ACCEPTED : 卖家在期限内接单
    ACCEPTED --> COMPLETED : 买家确认收货
    PENDING --> EXPIRED : 超时归还库存
    PENDING --> CANCELLED : 取消归还库存
    ACCEPTED --> CANCELLED : 取消归还库存
```

[OrderPolicy](src/main/java/cn/campustrade/order/OrderPolicy.java) 集中判断操作人、当前状态和接单期限。即使定时任务还没扫描到过期订单，卖家也不能在截止后接单。

## 技术栈

| 层次 | 技术与用途 |
| --- | --- |
| 前端 | Vue 3、TypeScript、Vite。构建后的网页由 Spring Boot 提供 |
| 接口与认证 | Java 17、Spring Boot 3、Spring MVC、Spring Security、JWT、BCrypt。身份认证与订单归属校验分开处理 |
| 数据与缓存 | MyBatis-Plus、MySQL 8、Redis。本地演示使用 H2 文件库和 Caffeine 进程内缓存 |
| 测试与交付 | JUnit 5、MockMvc、Maven Wrapper、OpenAPI、Swagger UI、Docker Compose |

## 快速启动

需要 JDK 17、Node.js 22 和 npm。首次构建需联网下载依赖。仓库提供完整源码和构建脚本，JAR 与前端构建目录在本机生成。默认演示模式可直接运行，无需安装 MySQL 或 Redis。

```sh
git clone https://github.com/wjh-000/CampusTrade.git
cd CampusTrade
```

**Windows PowerShell**

```powershell
.\build.cmd
.\run.cmd
```

**macOS / Linux**

```sh
(cd web && npm ci && npm run build) &&
  ./mvnw clean package &&
  java -jar target/campus-trade.jar
```

启动后访问 [校园市集](http://127.0.0.1:18081/) 或 [Swagger UI](http://127.0.0.1:18081/docs)。`GET /readyz` 返回 204 表示应用已就绪。若 18081 已占用，可在构建后执行 `java -jar target/campus-trade.jar --server.port=18082`，浏览器端口相应换成 18082。

**三分钟演示**　首次启动会生成 12 件商品。使用本地买家 `buyer` 下单，切换卖家 `seller` 在「我卖出的」接单，再切回买家确认收货。另下一单后取消，检查库存和消息。演示管理员为 `admin`，三个演示账号的密码均为 `Campus@123`。仅在本机使用演示账号和示例数据。

## 运行测试与部署

- 按快速启动完成网页构建后，运行 `./mvnw test`，Windows 用 `.\mvnw.cmd test`。第 32 轮完整回归在本地通过 195 项测试，详见[验收记录](docs/05-验收与接口.md)。
- 在独立演示库运行 `python scripts/smoke.py 18081`，脚本会创建测试账号、订单和商品。请用实际服务端口替换 18081。
- 使用 MySQL 8 和 Redis 时，可在 PowerShell 执行下面的 Docker Compose 命令。脚本会创建本机密钥文件，数据库与缓存使用独立容器。环境变量、超时配置和排错方法见[运行与部署手册](docs/运行与部署.md)。

```powershell
.\scripts\init-env.ps1
docker compose config --quiet
docker compose up --build -d --wait --wait-timeout 240
docker compose ps
```

本仓库用于学习和本地演示，未接入真实支付、物流或学校统一身份认证。演示配置仅供本机使用，部署前需单独配置密钥、访问控制和备份。

## 代码与资料导航

- [后端模块](src/main/java/cn/campustrade) · [前端组件](web/src) · [测试源码](src/test/java/cn/campustrade) · [SQL 分析](scripts/analyze.sql)
- [项目介绍](docs/01-项目介绍.md) · [知识点拆解](docs/02-知识点拆解.md) · [面试问答](docs/03-面试问答.md) · [口述稿](docs/04-口述稿.md)
- 克隆后可双击根目录的 `学习手册.html`，离线浏览六章内容和折叠式问答。
