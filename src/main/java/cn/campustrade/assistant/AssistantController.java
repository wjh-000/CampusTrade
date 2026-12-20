package cn.campustrade.assistant;

import cn.campustrade.common.Api;
import cn.campustrade.model.Account;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/assistant")
@Tag(name="校园助手")
public class AssistantController {
    public record Question(@NotBlank @Size(max=200) String question) {}
    private final AssistantService service;

    public AssistantController(AssistantService service) { this.service = service; }

    @Operation(summary="根据商品信息起草描述，结合90天内同类成交与在售样本估价，无样本返回空价格")
    @PostMapping("/listing")
    public Api<AssistantService.Suggestion> listing(@AuthenticationPrincipal Account user,
            @Valid @RequestBody AssistantService.Listing input) {
        return Api.ok(service.suggest(user.id,input));
    }

    @Operation(summary="在本地帮助库检索平台规则，不读取订单或执行交易")
    @PostMapping("/help")
    public Api<HelpIndex.Answer> ask(@Valid @RequestBody Question form) {
        return Api.ok(service.ask(form.question));
    }
}
