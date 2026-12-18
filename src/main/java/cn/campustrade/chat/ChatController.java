package cn.campustrade.chat;

import cn.campustrade.common.Api;
import cn.campustrade.mapper.ChatMapper;
import cn.campustrade.mapper.ChatMapper.*;
import cn.campustrade.model.Account;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@Tag(name = "07 商品私信")
@RestController
@RequestMapping("/api/chats")
public class ChatController {
    private final ChatService service;
    private final ChatMapper chats;

    public ChatController(ChatService service, ChatMapper chats) {
        this.service = service;
        this.chats = chats;
    }

    @Operation(summary = "从商品进入与卖家的会话")
    @PostMapping
    public Api<Summary> open(@AuthenticationPrincipal Account user, @RequestParam long itemId) {
        return Api.ok(service.open(user.id, itemId));
    }

    @Operation(summary = "进行中的单品订单复用商品会话，清仓包按订单独立建会话")
    @PostMapping("/orders/{id}")
    public Api<Summary> fromOrder(@AuthenticationPrincipal Account user, @PathVariable long id) {
        return Api.ok(service.fromOrder(user.id, id));
    }

    @Operation(summary = "本人已产生消息的会话，按最后一条消息倒序")
    @GetMapping
    public Api<Api.Page<Summary>> list(@AuthenticationPrincipal Account user,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int size) {
        return Api.ok(Api.page(page, size, () -> chats.count(user.id),
                limit -> chats.list(user.id, size, (page - 1) * size)));
    }

    @Operation(summary = "私信未读总数")
    @GetMapping("/unread")
    public Api<Long> unread(@AuthenticationPrincipal Account user) {
        return Api.ok(chats.unread(user.id));
    }

    @Operation(summary = "阅读会话，传入最早消息编号 before 继续向前取 30 条")
    @GetMapping("/{id}")
    public Api<ChatService.History> history(@AuthenticationPrincipal Account user, @PathVariable long id,
            @RequestParam(required=false) Long before) {
        return Api.ok(service.history(user.id, id, before == null ? Long.MAX_VALUE : before));
    }

    @Operation(summary = "发送文字私信，网络重试应使用相同 requestId")
    @PostMapping("/{id}")
    public Api<Message> send(@AuthenticationPrincipal Account user, @PathVariable long id,
            @RequestBody @Valid ChatService.Draft draft) {
        return Api.ok(service.send(user.id, id, draft));
    }

    @Operation(summary = "将收到的私信标为已读，包含指定编号 through")
    @PatchMapping("/{id}/read")
    public Api<Integer> read(@AuthenticationPrincipal Account user, @PathVariable long id, @RequestParam long through) {
        return Api.ok(service.read(user.id, id, through));
    }
}
