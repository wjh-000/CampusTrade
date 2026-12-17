package cn.campustrade.support;

import cn.campustrade.common.Api;
import cn.campustrade.model.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@Tag(name = "11 举报审核")
public class ReportController {
    private final ReportService service;
    public ReportController(ReportService service) { this.service = service; }

    @Operation(summary = "举报指定版本商品，同一人每版本一次")
    @PostMapping("/reports/{itemId}")
    public Api<Void> submit(@AuthenticationPrincipal Account user, @PathVariable long itemId,
                            @Valid @RequestBody ReportService.Complaint input) {
        service.submit(user.id, itemId, input);
        return Api.ok(null);
    }

    @Operation(summary = "本人提交的举报和处理结果")
    @GetMapping("/reports")
    public Api<Api.Page<ItemReport>> mine(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        return Api.ok(service.list(user.id, false, page, size));
    }

    @Operation(summary = "管理员查看待审核举报，resolved=true 查看已处理记录")
    @GetMapping("/admin/reports")
    public Api<Api.Page<ItemReport>> queue(@RequestParam(defaultValue="false") boolean resolved,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        return Api.ok(service.list(null, resolved, page, size));
    }

    @Operation(summary = "驳回 DISMISS、封禁商品 BLOCK、封禁并停用普通卖家 SUSPEND")
    @PatchMapping("/admin/reports/{id}")
    public Api<Void> decide(@AuthenticationPrincipal Account user, @PathVariable long id,
                            @Valid @RequestBody ReportService.Decision decision) {
        service.decide(user.id, id, decision);
        return Api.ok(null);
    }
}
