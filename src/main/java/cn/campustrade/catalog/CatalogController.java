package cn.campustrade.catalog;

import cn.campustrade.common.*;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.util.List;
import static cn.campustrade.catalog.CatalogService.*;

@Tag(name = "02 市集")
@RestController
@RequestMapping("/api")
public class CatalogController {
    private final CatalogService service;
    private final MarketCache cache;

    public CatalogController(CatalogService service, MarketCache cache) {
        this.service = service;
        this.cache = cache;
    }

    // 公开查询。只覆盖此操作的文档标记，实际访问权限由 SecurityConfig 管理。
    @SecurityRequirements
    @Operation(summary = "搜索在售商品，按价格区间筛选",
        description = """
            无需登录。价格以元为单位，不能小于 0。min 和 max 都可省略，也可只填一项。
            两端都包含在范围内。同时填写时，最低价不能高于最高价。

            - 用 `GET /api/items?min=268&max=268` 精确查找 268 元的商品。
            - `GET /api/items?min=300&max=200` 的价格区间填反，会返回 400，见 REVERSED_RANGE。
            - 没有符合条件的商品时返回 200，data.rows 为空数组，data.total 为 0。
            """,
        responses = {
            @ApiResponse(responseCode = "200", description = "商品分页结果。示例为全新演示库中标价 268 元的耳机，编号与时间仅作展示",
                content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiPageItem"),
                    examples = @ExampleObject(value = """
                        {"code":"OK","message":"成功","data":{"rows":[{
                          "id":11,"sellerId":3,"title":"头戴式蓝牙降噪耳机",
                          "description":"米白色，耳罩干净，通勤和自习都好用，附收纳袋。",
                          "category":"DIGITAL","quality":"GOOD","location":"东区一食堂","cover":"1",
                          "price":268.00,"stock":1,"sales":0,"status":"ACTIVE","version":0,
                          "createdAt":1760000000000,"updatedAt":1760000000000
                        }],"total":1,"page":1,"size":8}}
                        """))),
            @ApiResponse(responseCode = "400", description = "搜索参数无效。以下示例展示三种价格范围错误",
                content = @Content(mediaType = "application/json", schema = @Schema(implementation = Api.class),
                    examples = {
                        @ExampleObject(name = "NEGATIVE_MIN", summary = "最低价为负，min=-0.01", value = """
                            {"code":"INVALID","message":"最低价不能小于 0","data":null}
                            """),
                        @ExampleObject(name = "NEGATIVE_MAX", summary = "最高价为负，max=-0.01", value = """
                            {"code":"INVALID","message":"最高价不能小于 0","data":null}
                            """),
                        @ExampleObject(name = "REVERSED_RANGE", summary = "区间填反，min=300&max=200", value = """
                            {"code":"INVALID","message":"最低价不能高于最高价，请调整其中一项","data":null}
                            """)
                    }))
        })
    @GetMapping("/items")
    public Api<Api.Page<Item>> list(@RequestParam(defaultValue="") String q,
                                    @RequestParam(required=false) Category category,
                                    @RequestParam(required=false) Quality quality,
                                    @Parameter(description = "最低价（元），包含此金额。留空不限最低价",
                                            schema = @Schema(type = "number", minimum = "0"), example = "268")
                                    @RequestParam(required=false) BigDecimal min,
                                    @Parameter(description = "最高价（元），包含此金额。留空不限最高价",
                                            schema = @Schema(type = "number", minimum = "0"), example = "268")
                                    @RequestParam(required=false) BigDecimal max,
                                    @RequestParam(defaultValue="NEWEST") Sort sort,
                                    @RequestParam(defaultValue="1") int page,
                                    @RequestParam(defaultValue="8") int size) {
        return Api.ok(service.search(q, category, quality, min, max, sort, page, size, null, false));
    }

    @Operation(summary = "管理员查看当前应用实例的商品缓存统计",
            description = "按商品详情和热榜分别累计正常命中、空值命中、回源次数、被拒绝的回填和缓存读写错误。"
                    + "统计随进程重启清零。回源次数按加载动作计算，不等于 SQL 数。")
    @GetMapping("/admin/cache")
    public Api<MarketCache.Snapshot> cacheStats() { return Api.ok(cache.snapshot()); }

    @GetMapping("/items/hot")
    public Api<List<Item>> hot() { return Api.ok(cache.hot()); }

    @GetMapping("/items/{id}")
    public Api<Item> detail(@PathVariable long id) {
        var item = cache.detail(id);
        if (item == null) throw Problem.missing();
        return Api.ok(item);
    }

    @GetMapping("/me/items")
    public Api<Api.Page<Item>> mine(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="8") int size) {
        return Api.ok(service.search("", null, null, null, null, Sort.NEWEST, page, size, user.id, false));
    }

    @PostMapping("/items")
    public Api<Item> publish(@AuthenticationPrincipal Account user, @Valid @RequestBody Form form) {
        return Api.ok(service.save(user.id, null, form));
    }

    @PutMapping("/items/{id}")
    public Api<Item> edit(@AuthenticationPrincipal Account user, @PathVariable long id, @Valid @RequestBody Form form) {
        return Api.ok(service.save(user.id, id, form));
    }

    @PatchMapping("/items/{id}")
    public Api<Item> status(@AuthenticationPrincipal Account user, @PathVariable long id, @RequestParam boolean active) {
        return Api.ok(service.status(user.id, id, false, active));
    }
}
