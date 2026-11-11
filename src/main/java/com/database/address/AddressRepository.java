package com.database.address;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 地址库表读写（JdbcTemplate）。
 */
@Repository
public class AddressRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<Address> MAPPER = (rs, i) -> {
        Address a = new Address();
        a.setId(rs.getLong("id"));
        a.setAddress(rs.getString("address"));
        a.setCount(rs.getLong("count"));
        return a;
    };

    public AddressRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int insert(Address a) {
        return jdbc.update(
                "INSERT INTO address (address, count) VALUES (?, 0)",
                a.getAddress());
    }

    public List<Address> findAll() {
        return jdbc.query("SELECT * FROM address ORDER BY id DESC", MAPPER);
    }

    /** 随机取一条地址（SQLite ORDER BY RANDOM() LIMIT 1） */
    public Address findRandom() {
        List<Address> list = jdbc.query("SELECT * FROM address ORDER BY RANDOM() LIMIT 1", MAPPER);
        return list.isEmpty() ? null : list.get(0);
    }

    public long count() {
        Long c = jdbc.queryForObject("SELECT COUNT(*) FROM address", Long.class);
        return c == null ? 0 : c;
    }

    public int deleteById(long id) {
        return jdbc.update("DELETE FROM address WHERE id = ?", id);
    }

    /** 使用次数 +1（返回受影响行数，0 表示地址不存在） */
    public int incrementCount(long id) {
        return jdbc.update("UPDATE address SET count = count + 1 WHERE id = ?", id);
    }
}
