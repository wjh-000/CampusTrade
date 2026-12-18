package cn.campustrade.community;

import cn.campustrade.catalog.CatalogService.Category;
import cn.campustrade.common.*;
import cn.campustrade.mapper.CommunityMapper;
import cn.campustrade.mapper.CommunityMapper.*;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;

@RestController
@RequestMapping("/api/community")
@Tag(name="同校、求购与关注")
public class CommunityController {
    public record Demand(@NotBlank @Size(max=40) String keyword, @NotNull Category category,
                         @NotNull @Positive @Digits(integer=7,fraction=2) BigDecimal budget) {}
    private final CommunityMapper mapper;
    private final CommunityService service;

    public CommunityController(CommunityMapper mapper, CommunityService service) {
        this.mapper = mapper;
        this.service = service;
    }

    @Operation(summary="卖家公开名片，不返回认证申请或学校名称")
    @GetMapping("/sellers/{id}")
    public Api<Seller> profile(@AuthenticationPrincipal Account user, @PathVariable long id) {
        return Api.ok(service.seller(user.id,id));
    }

    @Operation(summary="关注卖家，重复点击只保留一条关系")
    @PutMapping("/follows/{id}")
    public Api<Boolean> follow(@AuthenticationPrincipal Account user, @PathVariable long id) {
        if (user.id == id) throw Problem.bad("不能关注自己");
        service.seller(user.id,id);
        mapper.follow(user.id,id,System.currentTimeMillis());
        return Api.ok(true);
    }

    @Operation(summary="取消关注，停止后续上新通知")
    @DeleteMapping("/follows/{id}")
    public Api<Boolean> unfollow(@AuthenticationPrincipal Account user, @PathVariable long id) {
        mapper.unfollow(user.id,id);
        return Api.ok(false);
    }

    @Operation(summary="我的关注列表")
    @GetMapping("/follows")
    public Api<Api.Page<Seller>> follows(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="12") int size) {
        return Api.ok(Api.page(page,size,() -> mapper.followCount(user.id),
                ignored -> mapper.follows(user.id,size,(page-1)*size)));
    }

    @Operation(summary="查看关注动态、同校在售商品或某条求购的匹配结果")
    @GetMapping("/items")
    public Api<Api.Page<Item>> feed(@AuthenticationPrincipal Account user, @RequestParam CommunityService.Feed feed,
            @RequestParam(required=false) Long wantedId, @RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="8") int size) {
        return Api.ok(service.feed(user.id,feed,wantedId,q,page,size));
    }

    @Operation(summary="求购广场，mine=true 时只返回本人需求，含已结束的记录")
    @GetMapping("/wants")
    public Api<Api.Page<Want>> wants(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="false") boolean mine, @RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="12") int size) {
        return Api.ok(Api.page(page,size,() -> mapper.wantCount(user.id,mine),
                ignored -> mapper.wants(user.id,mine,size,(page-1)*size)));
    }

    @Operation(summary="发布求购，按标题关键词、类别和单价上限匹配")
    @PostMapping("/wants")
    public Api<Boolean> post(@AuthenticationPrincipal Account user, @Valid @RequestBody Demand form) {
        mapper.post(user.id,form.keyword.strip(),form.category.name(),form.budget,System.currentTimeMillis());
        return Api.ok(true);
    }

    @Operation(summary="本人结束求购或管理员下架，停止后续匹配提醒")
    @DeleteMapping("/wants/{id}")
    public Api<Boolean> close(@AuthenticationPrincipal Account user, @PathVariable long id) {
        if (mapper.close(id,user.id,"ADMIN".equals(user.roleName)) != 1) throw Problem.missing();
        return Api.ok(true);
    }
}
