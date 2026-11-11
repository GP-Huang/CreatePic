package com.database.address;

/**
 * 地址库表实体：id(唯一), address(一行地址), count(使用次数)。
 */
public class Address {
    private Long id;
    private String address;
    private Long count;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }

    public Long getCount() { return count; }
    public void setCount(Long count) { this.count = count; }
}
