package com.lcms.repository;

import com.lcms.model.Status;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 跟单状态表读写（JdbcTemplate）。
 */
@Repository
public class StatusRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<Status> MAPPER = (rs, i) -> {
        Status s = new Status();
        s.setId(rs.getLong("id"));
        s.setName(rs.getString("name"));
        return s;
    };

    public StatusRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Status> findAll() {
        return jdbc.query("SELECT * FROM lcms_status ORDER BY id ASC", MAPPER);
    }

    /** 按名称取状态 id（不存在返回 null） */
    public Long findIdByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        List<Long> ids = jdbc.query("SELECT id FROM lcms_status WHERE name = ? LIMIT 1",
                (rs, i) -> rs.getLong(1), name.trim());
        return ids.isEmpty() ? null : ids.get(0);
    }

    public int insert(Status s) {
        return jdbc.update("INSERT INTO lcms_status (name) VALUES (?)", s.getName());
    }

    public int update(Status s) {
        return jdbc.update("UPDATE lcms_status SET name=? WHERE id=?", s.getName(), s.getId());
    }

    public int delete(Long id) {
        return jdbc.update("DELETE FROM lcms_status WHERE id = ?", id);
    }
}
