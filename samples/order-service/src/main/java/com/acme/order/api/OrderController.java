package com.acme.order.api;

import com.acme.order.application.OrderService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping("/{orderId}")
    public Map<String, Object> getOrder(@PathVariable long orderId) {
        return orderService.getOrder(orderId);
    }

    @GetMapping
    public List<Map<String, Object>> getOrders() {
        return orderService.getRecentOrders();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public long placeOrder(@RequestBody Map<String, Object> request) {
        return orderService.placeOrder(request);
    }
}
