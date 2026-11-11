package com.lcms.repository;

import com.lcms.model.DeletedRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 删除记录表读写（JdbcTemplate）。
 */
@Repository
public class DeletedRecordRepository {

    private final JdbcTemplate jdbc;

    public DeletedRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int insert(DeletedRecord d) {
        return jdbc.update(
                "INSERT INTO lcms_deleted (table_name, record_id, data, deleted_at) VALUES (?, ?, ?, ?)",
                d.getTableName(), d.getRecordId(), d.getData(), d.getDeletedAt());
    }
}
