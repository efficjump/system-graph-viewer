package com.acme.order.application;

import com.acme.order.persistence.CustomerMapper;
import com.acme.order.persistence.InventoryMapper;
import com.acme.order.persistence.OrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class OrderService {
    private final OrderMapper orderMapper;
    private final CustomerMapper customerMapper;
    private final InventoryMapper inventoryMapper;

    public OrderService(
            OrderMapper orderMapper,
            CustomerMapper customerMapper,
            InventoryMapper inventoryMapper
    ) {
        this.orderMapper = orderMapper;
        this.customerMapper = customerMapper;
        this.inventoryMapper = inventoryMapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getOrder(long orderId) {
        return orderMapper.findOrderDetail(orderId);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getRecentOrders() {
        return orderMapper.findRecentOrders(50);
    }

    @Transactional
    public long placeOrder(Map<String, Object> request) {
        long customerId = ((Number) request.get("customerId")).longValue();
        customerMapper.requireActiveCustomer(customerId);
        inventoryMapper.reserveStock(request);
        orderMapper.insertOrder(request);
        orderMapper.insertOrderItems(request);
        return ((Number) request.get("id")).longValue();
    }
}
