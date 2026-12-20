package cn.campustrade.support;

import cn.campustrade.ops.MediaStore;
import cn.campustrade.common.*;
import cn.campustrade.mapper.SupportMapper;
import cn.campustrade.mapper.SupportMapper.Ticket;
import cn.campustrade.model.Account;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
@Tag(name = "10 售后与仲裁")
public class SupportController {
    private final MediaStore media;
    private final SupportService service;
    private final SupportMapper cases;

    public SupportController(SupportService service, SupportMapper cases, MediaStore media) {
        this.media = media;
        this.service = service;
        this.cases = cases;
    }

    @Operation(summary = "买家在收货后七天内申请售后，可附一张私有图片凭证")
    @PostMapping(value="/support/{id}", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Api<Void> apply(@AuthenticationPrincipal Account user, @PathVariable long id,
            @RequestParam String reason, @RequestParam(required=false) MultipartFile file) {
        service.apply(user.id, id, reason, file);
        return Api.ok(null);
    }

    @Operation(summary = "订单双方或管理员查看售后详情")
    @GetMapping("/support/{id}")
    public Api<Ticket> get(@AuthenticationPrincipal Account user, @PathVariable long id) {
        return Api.ok(service.visible(user, id));
    }

    @Operation(summary = "鉴权读取凭证，禁止缓存")
    @GetMapping("/support/{id}/proof")
    public ResponseEntity<byte[]> proof(@AuthenticationPrincipal Account user, @PathVariable long id) {
        if (!service.visible(user, id).hasProof()) throw Problem.missing();
        var file = cases.proof(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(file.mediaType())).body(media.read(file.content()));
    }

    @Operation(summary = "卖家同意售后或提出异议转仲裁")
    @PatchMapping("/support/{id}")
    public Api<Void> reply(@AuthenticationPrincipal Account user, @PathVariable long id,
                           @Valid @RequestBody SupportService.Reply reply) {
        service.respond(user.id, id, reply);
        return Api.ok(null);
    }

    @Operation(summary = "待处理与争议中的售后，按更新时间排序")
    @GetMapping("/admin/support")
    public Api<Api.Page<Ticket>> queue(@RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        return Api.ok(Api.page(page, size, cases::count, limit -> cases.queue(size, (page - 1) * size)));
    }

    @Operation(summary = "裁决售后，version 填最新 updatedAt，不能处理本人订单")
    @PatchMapping("/admin/support/{id}")
    public Api<Void> decide(@AuthenticationPrincipal Account user, @PathVariable long id,
                            @Valid @RequestBody SupportService.Decision decision) {
        service.decide(user.id, id, decision);
        return Api.ok(null);
    }
}
