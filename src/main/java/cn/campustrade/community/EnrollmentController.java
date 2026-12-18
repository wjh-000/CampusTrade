package cn.campustrade.community;

import cn.campustrade.common.Api;
import cn.campustrade.mapper.EnrollmentMapper;
import cn.campustrade.mapper.EnrollmentMapper.Application;
import cn.campustrade.model.Account;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@Tag(name="校园认证")
public class EnrollmentController {
    public enum Queue { PENDING, VERIFIED }
    public record Apply(@NotBlank @Size(min=2,max=48) @Pattern(regexp="[\\p{L}\\p{N} ·（）()\\-]+") String school) {}
    public record Review(@NotNull EnrollmentService.Decision decision, @NotNull @PositiveOrZero Integer version) {}
    private final EnrollmentMapper mapper;
    private final EnrollmentService service;

    public EnrollmentController(EnrollmentMapper mapper, EnrollmentService service) {
        this.mapper = mapper;
        this.service = service;
    }

    @Operation(summary="查看本人认证状态")
    @GetMapping("/me/enrollment")
    public Api<Application> status(@AuthenticationPrincipal Account user) {
        return Api.ok(mapper.get(user.id));
    }

    @Operation(summary="学生提交学校全称，等待管理员线下核验")
    @PostMapping("/me/enrollment")
    public Api<Application> apply(@AuthenticationPrincipal Account user, @Valid @RequestBody Apply form) {
        return Api.ok(service.apply(user, form.school));
    }

    @Operation(summary="管理员查询待审或已认证学生")
    @GetMapping("/admin/enrollments")
    public Api<Api.Page<Application>> list(@RequestParam(defaultValue="PENDING") Queue state,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        return Api.ok(Api.page(page,size,() -> mapper.count(state.name()),
                ignored -> mapper.list(state.name(),size,(page-1)*size)));
    }

    @Operation(summary="核验通过、驳回或撤销学籍认证，需提交页面版本")
    @PatchMapping("/admin/enrollments/{id}")
    public Api<Boolean> review(@AuthenticationPrincipal Account admin, @PathVariable long id,
                               @Valid @RequestBody Review form) {
        service.review(admin.id, id, form.decision, form.version);
        return Api.ok(true);
    }
}
