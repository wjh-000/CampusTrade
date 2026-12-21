package cn.campustrade.ops;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 仅供部署探测。端口开放时，Bootstrap 等启动任务可能仍在执行。 */
@Hidden
@RestController
class ReadinessController {
    private final ApplicationAvailability availability;

    ReadinessController(ApplicationAvailability availability) {
        this.availability = availability;
    }

    // 公网平台使用 200。原 Compose 探针保持 204 契约。
    @GetMapping("/healthz")
    ResponseEntity<Void> health() {
        return availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC
                ? ResponseEntity.ok().build() : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    @GetMapping("/readyz")
    ResponseEntity<Void> ready() {
        boolean ready = availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC;
        // 只返回状态码，不暴露组件详情，也不为每次检查查询商品或写入业务数据。
        return ResponseEntity.status(ready ? HttpStatus.NO_CONTENT : HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
