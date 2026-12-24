# CampusTrade ｜ 校园二手交易平台

[![Java 17、Redis 及容器验收](https://github.com/wjh-000/CampusTrade/actions/workflows/compose.yml/badge.svg)](https://github.com/wjh-000/CampusTrade/actions/workflows/compose.yml)

学生在平台发布闲置、私聊议价并预约面交。以一件二手相机为例，系统要防止多人同时买走最后一件，还要保证断网重试不重复扣库存、卖家改价后旧查询不会把旧价重新写进缓存。

**Java 17、Spring Boot 3、MyBatis-Plus、MySQL 8、Redis、Vue 3、TypeScript**

[快速启动](#快速启动) · [工程验证](docs/08-工程验证与简历.md) · [数据库结构](src/main/resources/db/migration) · [测试手册](docs/05-验收与接口.md) · [部署指南](docs/运行与部署.md)

## 三个可以复现的场景

| 问题 | 本机隔离测试结果 | 关键代码 |
|---|---|---|
| 8 人同时抢最后 1 件 | 1 单成功、7 次冲突，同时取消仅回补 1 件 | [条件扣减](src/main/java/cn/campustrade/mapper/ItemMapper.java) 和 [下单事务](src/main/java/cn/campustrade/order/OrderService.java) |
| 同一买家并发重试 8 次 | 8 次返回相同订单号，仅扣 1 件 | [交易验证脚本](scripts/smoke.py) |
| 32 个请求同时打开同一商品 | 1 次详情回源、31 次内容命中，卖家状态仍逐次校验 | [缓存读取](src/main/java/cn/campustrade/catalog/MarketCache.java) 和 [并发测试](src/test/java/cn/campustrade/catalog/MarketCacheTest.java) |

程序包内执行 `python scripts/qa.py smoke cache` 即可复现。脚本为每组测试启动独立的 H2 内存库，使用 Caffeine 本机缓存。Redis 的实际脚本由单独的 [Java 17 和 Redis 7 验收](.github/workflows/compose.yml) 执行。以上结果验证特定操作的正确性，不代表公网吞吐量。

![本机演示市集，使用内置样例商品](docs/assets/market.png)

## 卖家从 100 元改到 80 元，为什么新访客还能看到旧价？

复现时先暂停拿到 100 元的旧查询，等改价事务提交并清除缓存，再让旧查询继续。原版会把 100 元重新写入，下一位访客也会读到旧价。现在加载者先占用一个有时限的标记，写入前必须原子核对标记。卖家提交后删除同一个键，旧查询就失去了回填资格。已经发出的请求仍可能收到先前的快照，下单时始终由数据库核价扣库存。

- [三组确定性回归](src/test/java/cn/campustrade/catalog/CacheRaceTest.java) 分别验证改价、热榜下架和重新上架，不靠随机等待触发问题。
- [存储实现](src/main/java/cn/campustrade/catalog/MarketStore.java) 分别使用 Caffeine 条件替换与 Redis Lua 脚本。[Redis 集成测试](src/test/java/cn/campustrade/catalog/MarketRedisIT.java) 让两个缓存实例共享同一 Redis。
- 管理员在「管理 → 缓存监测」查看分类计数、过期回填拦截和清理重试。接口仅返回当前实例的汇总，不暴露商品键、账号或配置。

<details>
<summary>查看缓存监测实测截图</summary>

![管理员监测面板](docs/assets/cache-dashboard.png)

[手机宽度截图](docs/assets/cache-mobile.png)。截图来自独立的浏览器测试，19 次详情读取中有 12 次内容命中、3 次空值命中和 4 次回源，和上面的 32 请求实验分开统计。

</details>

## 架构与运行方式

```mermaid
flowchart LR
    UI[Vue 3 网页] --> API[Spring MVC 与 Spring Security]
    API --> Market[商品与检索]
    API --> Orders[订单与面交]
    API --> Ops[管理与核对]
    Market --> Cache[Redis 或本机 Caffeine]
    Market --> DB[(MySQL 或 H2)]
    Orders --> DB
    Orders -->|事务提交后失效| Cache
    Ops -->|读取汇总| Cache
    DB -. 扩展环境的任务表 .-> Worker[RabbitMQ 投递与消费]
```

应用按业务模块组织在同一个 Spring Boot 服务中。默认本地演示和 Railway 展示站都用 H2 与 Caffeine。Docker 基础组合运行 MySQL 和 Redis，扩展组合加入 RabbitMQ、MinIO 和 Elasticsearch。公网展示关闭演示账号和模拟支付，交易在线下面交完成。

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

**三分钟演示**　首次启动有 12 件商品。用两个独立浏览器窗口分别登录 `buyer` 和 `seller`。买家收藏耳机并私聊卖家，卖家在「我的发布」降价，买家到「消息 → 交易通知」核对，再从收藏下单。卖家到「我卖出的」接单并提议面交，买家刷新订单、确认预约，验货后单独确认收货。另下一单后取消，检查库存和消息。演示管理员为 `admin`，三个演示账号的密码均为 `Campus@123`。仅在本机使用演示账号和示例数据。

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
| 买卖双方 | 文字私聊、预约、确认与改约，接收变更提醒 |
| 买家 | 收藏、接收降价提醒、下单、查看我买到的、取消订单、确认收货和查看通知 |
| 卖家 | 上传多图、设置封面、发布商品、编辑、下架、查看我卖出的、接单和取消 |
| 管理员 | 管理用户和商品、查看订单、取消进行中的订单、仲裁售后、处理举报 |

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
| 即时消息 | Jakarta WebSocket 维护浏览器长连接，HTTP 接口校验身份、读写私信。当前按单个应用实例设计 |
| 接口与认证 | Java 17、Spring Boot 3、Spring MVC、Spring Security、JWT、BCrypt。身份认证与订单归属校验分开处理 |
| 数据与缓存 | MyBatis-Plus、MySQL 8、Redis。本地演示使用 H2 文件库和 Caffeine 进程内缓存 |
| 测试与交付 | JUnit 5、MockMvc、Maven Wrapper、OpenAPI、Swagger UI、Docker Compose |

## 运行测试与部署

- 按快速启动完成网页构建后，运行 `./mvnw test`，Windows 用 `.\mvnw.cmd test`。使用 `verify` 可额外生成 JaCoCo 行和分支覆盖率报告，详见[验收记录](docs/05-验收与接口.md)。
- 执行 `python scripts/qa.py smoke cache`，以临时数据库分组验证抢单、重复提交、缓存和权限。无需手动清库。
- [第一阶段双窗口验收](scripts/phase-one.cjs)、[第二阶段三角色验收](scripts/phase-two.cjs)、[第三阶段优惠验收](scripts/phase-three.cjs)、[第四阶段校园交易验收](scripts/phase-four.cjs) 和 [第五、六阶段交易验收](scripts/phase-six.cjs) 均使用独立浏览器会话。复现方法见[运行与部署手册](docs/运行与部署.md)。
- 启动 Docker 后可单独运行 `python scripts/verify-compose.py`。与 GitHub Actions 共用的[验收脚本](scripts/verify-compose.py)会生成临时密码、端口、项目和数据卷，实际启动六个容器，跑 HTTP 并发用例，核对 Redis 缓存，重启应用并检查订单数，最后清理测试资源。只检查配置时追加 `--config-only`。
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
- 克隆后可双击根目录的 `学习手册.html`，离线浏览八章内容和折叠式问答。

## 业务功能与部署演进

<details>
<summary>展开完整功能、业务示例及各阶段部署说明</summary>

## 第十四阶段 · Railway 免费托管

[部署步骤](docs/运行与部署.md#第十四阶段) · [低内存镜像](Dockerfile.railway) · [重建验收](scripts/verify-railway.py)。免费展示版只运行一个服务，使用 H2 文件库和挂载到 `/data` 的持久卷。访客可浏览，扫码打开公网首页，点「立即注册」，填写账号、密码、昵称和学校或校区即可注册，交易仅支持面交。不要导入真实个人资料。免费服务可能休眠或因额度耗尽停止，仓库本身不提供在线站点。

## 第十三阶段 · 没有服务器也能演练上线

带 JAR 的 Windows 交付包双击 `preview.cmd`，从源码克隆后请先运行 `build.cmd`。需要 Java 17+ 和 Python 3.10+。看到邀请码后打开 [本机试用页](http://127.0.0.1:18083/)，用普通窗口和无痕窗口分别注册，完成一次面交。首次市集为空，退出清空本次数据。

[分步指南](docs/运行与部署.md#第十三阶段) · [演练脚本](scripts/verify-prod.py) · [Actions 验收](https://github.com/wjh-000/CampusTrade/actions/workflows/compose.yml)。独立部署配置启用 MySQL 8.4、Redis 和应用容器，限制注册，关闭在线接口文档和模拟钱包，提供备份、隔离恢复和可选更新。仓库和临时验收机均不托管长期网站。

## 第十二阶段 · 异地访问加速

双击 `share.cmd`，在电脑打开 `tmp/share/index.html`，扫描当前手机通用入口。首次使用需联网安装分享依赖。只使用临时测试资料，Tunnelmole 生成的域名可能包含网络出口 IP。结束时双击 `stop-share.cmd`。

- [静态资源版本](https://github.com/wjh-000/CampusTrade/tree/283185f2adc01bba597c60f3787b5dfd82167612/assets)独立发布到 `codex/web-cdn`。jsDelivr 分发 Vue 分包、样式及 12 张 WebP 封面。邀请首页、动态接口、上传内容仍由本机提供。CDN 失败时可切回内置前端。
- [实测与局限](docs/05-验收与接口.md#第十二阶段公网测速) · [启动及发布说明](docs/运行与部署.md#第十二阶段公网加速)。三轮手机宽度浏览器首张商品卡可见的中位数为 3.37 秒。免费线路可能波动，当前电脑需在线。

## 第十一阶段 · 受邀体验

[手机与电脑访问指南](docs/运行与部署.md#受邀体验)。运行 `python scripts/share.py` 开启局域网体验，加 `--public` 同时申请临时 HTTPS 网址。使用独立内存库，默认四小时结束，数据不保留。邀请链接和二维码只提供给受邀者，不提交仓库。原本机版继续独立运行。

扫码时请使用 `tmp/share/index.html` 中最新的手机通用入口，同一 Wi-Fi 也可使用。脚本会检查网址、撤下失效二维码并尝试重连。不要使用旧截图。

## 第七至第十阶段 · 交易可靠性与智能检索

打开市集搜索“300 元以内的耳机”，或用管理员登录，试试「交易核对」「操作审计」「风险复核」和按日期导出报表。默认演示直接运行。要体验消息队列、对象存储和独立搜索引擎，请使用[扩展部署](docs/运行与部署.md#第七至第十阶段)。

| 阶段 | 已实现的能力 | 阅读入口 |
|---|---|---|
| 七 · 服务接入 | RabbitMQ 投递上新与订单到期任务，数据库任务表保留待重试记录。MinIO 私有桶保存商品图、头像和凭证。请求限流，Flyway 管理数据库升级 | [消息消费](src/main/java/cn/campustrade/ops/QueueWorker.java) · [图片存储](src/main/java/cn/campustrade/ops/MediaStore.java) |
| 八 · 并发和性能 | Redis Lua 秒杀预扣，事务失败和取消后失效。分组保护热点重建，缓存删除补偿，定时核对订单、库存、促销、钱包，增加游标分页与 JaCoCo 覆盖率 | [秒杀](src/main/java/cn/campustrade/promotion/FlashGate.java) · [压力测试](scripts/load.js) |
| 九 · 后台 | 桌面侧栏、窄屏导航、状态筛选、批量启停与事务审计。看板支持连续 1–90 天、模拟退款和 CSV 导出 | [用户管理](web/src/AdminUsers.vue) · [运营看板](web/src/Insights.vue) |
| 十 · 搜索与辅助 | 预算与成色解析、输入联想、Elasticsearch 全文相关度、最近成交估价、相似用户推荐、规则问答、相似图片与可选本机视觉模型、风险复核 | [搜索](src/main/java/cn/campustrade/catalog/DiscoverySearch.java) · [发布辅助](src/main/java/cn/campustrade/assistant/ListingAdvisor.java) |

[验收方式和性能数据](docs/05-验收与接口.md) · [扩展组合](compose.plus.yaml) · [代码增量](docs/phase-seven-ten.patch)。项目仍是单体应用，演示钱包不对接真实资金。

## 第五、六阶段 · 从谈价到当面取货

在两个独立窗口分别点「买家」和「卖家」。买家打开 268 元耳机，点「我要议价」报 200 元。卖家在「订单 → 我的议价」还价 220 元。买家接受后点「协议价下单」，卖家接单。双方打开「面交与取货码」，买家生成二维码，卖家拍照或选图识别，也可输入八位数字。核验通过，买家验货后确认收货。全程只涉及线下确认或模拟余额。

| 场景 | 可以验证的结果 | 代码 |
|---|---|---|
| 商品与校园 | 停用卖家从市集、热榜与详情隐藏。求购降至预算和重新上架都会提醒。校区和认证学校提供可搜索的候选词 | [CatalogService](src/main/java/cn/campustrade/catalog/CatalogService.java) |
| 清仓与通知 | 整包订单独立私聊，已完成订单逐件计入推荐。商品、订单通知可打开对应详情，订单内可查看售后与时间线 | [ChatService](src/main/java/cn/campustrade/chat/ChatService.java) |
| 面交管理 | 接单后默认 48 小时，支持延期与管理员处理。取货码有效 5 分钟，核验和收货分两步 | [Handover](src/main/java/cn/campustrade/order/Handover.java) |
| 单件报价 | 买家报价、卖家还价、双方接受后按协议下单。各轮有效 24 小时。下单再锁库存，一份协议只能用一次 | [Bargains](src/main/java/cn/campustrade/order/Bargains.java) |
| 候补与卖家主页 | 售罄可排队，每补一件按顺序提醒一人。主页展示在售商品、关注人数与交易信用 | [WaitList](src/main/java/cn/campustrade/catalog/WaitList.java) |

[逐步测试与预期结果](docs/05-验收与接口.md) · [从旧数据库升级及一分钟超时演示](docs/运行与部署.md#第五六阶段升级与复测) · [两阶段增量](docs/phase-five-six.patch)

## 第四阶段 · 从同校求购到毕业清仓

用买家和卖家两个窗口试一遍。买家在「求购广场」发布“耳机”，分类选数码电子，预算 300 元。卖家在「毕业季」把 268 元耳机和 129 元键盘打包卖 350 元。买家看到的单品匹配和整包购买是两个独立入口，库存来自同一批商品。

| 模块 | 体验与设计 | 代码入口 |
|---|---|---|
| 校园认证 | 学生提交学校全称，管理员线下核验后在线审核。同校频道只展示其他已认证同校卖家的商品。无需上传证件 | [EnrollmentService](src/main/java/cn/campustrade/community/EnrollmentService.java) |
| 求购广场 | 关键词、分类和预算上限匹配现货。符合条件的新品会触发提醒，结束需求后停止 | [CommunityService](src/main/java/cn/campustrade/community/CommunityService.java) |
| 关注卖家 | 详情页关注或取消，关注动态按最近上架展示。首次发布时批量写入站内通知 | [CommunityMapper](src/main/java/cn/campustrade/mapper/CommunityMapper.java) |
| 毕业季 | 批选 2 至 6 件在售商品组成清仓包，每款 1 件。按编号顺序锁库存，全包共用一笔订单、付款和售后 | [GraduationService](src/main/java/cn/campustrade/order/GraduationService.java) |
| 校园助手 | 发布页起草可编辑文案，按近邻商品的挂牌价估算参考价。智能客服在本地帮助库检索答案 | [AssistantService](src/main/java/cn/campustrade/assistant/AssistantService.java) · [HelpIndex](src/main/java/cn/campustrade/assistant/HelpIndex.java) |

默认无需模型或 API 密钥。文案使用事实模板，可选本机 Ollama 润色。参考价来自在售样本，缺少样本时保留空值。客服只解释平台规则。校园认证为项目内人工审核，未接入学校学籍系统。详见[复现与配置](docs/运行与部署.md)。

## 第三阶段 · 从浏览推荐到优惠成交

用两个独立浏览器窗口登录卖家和买家。卖家进入「我的发布 → 设置优惠」，给 268 元耳机发一张减 8 元的券。买家进入「市集 → 领券秒杀」，领券后点「查看商品」，确认下单价为 260 元。接单、收货后，管理员进入「管理 → 运营看板」，查看当天新增的一笔 260 元成交。

| 场景 | 设计与边界 | 代码入口 |
|---|---|---|
| 浏览足迹与猜你喜欢 | 按品类汇总近 30 天足迹、收藏和完成订单。无历史时按销量和新品排序。足迹仅本人可见，可清空 | [DiscoveryMapper](src/main/java/cn/campustrade/mapper/DiscoveryMapper.java) |
| 管理员看板 | 展示近七天成交额、订单数、新增用户与当前在售分类。成交额按折后价计算，包含线下订单，不扣售后退款 | [InsightsController](src/main/java/cn/campustrade/admin/InsightsController.java) · [前端图表](web/src/Insights.vue) |
| 单品券与秒杀 | 卖家为自己的商品让利，每单选一个活动。原价和秒杀共用库存，活动另有名额。锁行与条件更新防止超卖，取消或超时返还资格 | [PromotionService](src/main/java/cn/campustrade/promotion/PromotionService.java) · [下单事务](src/main/java/cn/campustrade/order/OrderService.java) |

## 第二阶段 · 一笔 268 元订单如何退款

在「个人信息 → 我的钱包」模拟充值 300 元，买家预订耳机，卖家接单。买家点击「模拟支付」，余额变为 32 元。确认收货后，卖家能看到 268 元待结算收入。买家上传凭证，卖家提出异议，管理员核对后同意退款，买家余额回到 300 元。全部操作仅使用虚拟金额。

| 业务 | 关键规则 | 代码入口 |
| --- | --- | --- |
| 交易互评与信用 | 完成订单后双方各评一次，1–5 星。按收到的评价计算信用，初始 80 分 | [ReviewService](src/main/java/cn/campustrade/order/ReviewService.java) |
| 模拟钱包 | 充值防重、支付按订单计价、取消自动退回、收货后 7 天保护、定时结算和收支流水 | [WalletService](src/main/java/cn/campustrade/wallet/WalletService.java) |
| 售后与纠纷 | 订单双方及管理员可查看凭证。申请后暂停结算，卖家可同意或转仲裁。线下付款只记录协商结果 | [SupportService](src/main/java/cn/campustrade/support/SupportService.java) |
| 举报与审核 | 保留举报时的标题、描述、封面。支持驳回、封禁商品、停用普通卖家，举报人可查看记录 | [ReportService](src/main/java/cn/campustrade/support/ReportService.java) |

```mermaid
flowchart LR
    A[模拟支付] --> B[暂存]
    B -->|面交前取消| C[全额退回]
    B -->|确认收货| D[七天保护]
    D -->|到期或买家提前结算| E[卖家入账]
    D -->|申请售后| F[暂停结算]
    F -->|售后通过| C
    F -->|管理员驳回| E
```

## 第一阶段 · 从看图到约好面交

| 试一试 | 可讲清楚的设计 | 关键代码 |
| --- | --- | --- |
| 收藏商品，切到卖家降价 | 收藏不占库存，改价和写通知一起成功或回滚 | [FavoriteMapper](src/main/java/cn/campustrade/mapper/FavoriteMapper.java) |
| 在商品页发私信，从订单继续聊 | 两个入口复用会话，消息入库后通过 WebSocket 提示刷新。支持未读数、已读回执和历史翻页 | [ChatService](src/main/java/cn/campustrade/chat/ChatService.java) · [ChatSocket](src/main/java/cn/campustrade/chat/ChatSocket.java) |
| 约图书馆面交，再改到教学楼 | 新提议需对方确认。版本号阻止旧页面错误确认，订单原地点保留 | [MeetingService](src/main/java/cn/campustrade/order/MeetingService.java) |
| 上传多张照片并更换封面 | 每件最多 6 张，检查照片归属，按比例缩小大图，键盘或滑动切图 | [ImageCodec](src/main/java/cn/campustrade/common/ImageCodec.java) · [Carousel](web/src/Carousel.vue) |

</details>
