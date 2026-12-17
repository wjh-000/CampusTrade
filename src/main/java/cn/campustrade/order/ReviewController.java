package cn.campustrade.order;

import cn.campustrade.common.Api;
import cn.campustrade.model.Account;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name = "08 评价与信用")
@RequestMapping("/api")
public class ReviewController {
    private final ReviewService service;
    public ReviewController(ReviewService service) { this.service = service; }

    @Operation(summary = "完成订单后双方互评，每方一次，1–5 星")
    @PostMapping("/reviews/{orderId}")
    public Api<Void> review(@AuthenticationPrincipal Account user, @PathVariable long orderId,
                            @Valid @RequestBody ReviewService.Rating rating) {
        service.review(user.id, orderId, rating);
        return Api.ok(null);
    }

    @Operation(summary = "查看信用分与收到的评价，不返回订单号或评价人身份")
    @GetMapping("/reputation/{id}")
    public Api<ReviewService.Reputation> profile(@PathVariable long id, @RequestParam(defaultValue="1") int page,
                                                @RequestParam(defaultValue="5") int size) {
        return Api.ok(service.profile(id, page, size));
    }
}
