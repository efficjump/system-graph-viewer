package com.acme.order.persistence;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.Map;

@Mapper
public interface CustomerMapper {
    @Select("select id, name, email, status from customers where id = #{customerId}")
    Map<String, Object> findCustomer(long customerId);

    Map<String, Object> requireActiveCustomer(long customerId);
}
