package com.lcms.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lcms.model.DeletedRecord;
import com.lcms.repository.DeletedRecordRepository;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 删除留痕：账号/订单删除时，把完整记录（含原表 id）序列化后写入 lcms_deleted。
 */
@Service
public class DeleteLogService {

    private static final Logger log = LogManager.getLogger(DeleteLogService.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final DeletedRecordRepository repo;
    private final ObjectMapper mapper = new ObjectMapper();

    public DeleteLogService(DeletedRecordRepository repo) {
        this.repo = repo;
    }

    public void log(String tableName, Long recordId, Object record) {
        try {
            String json = mapper.writeValueAsString(record);
            DeletedRecord d = new DeletedRecord();
            d.setTableName(tableName);
            d.setRecordId(recordId);
            d.setData(json);
            d.setDeletedAt(LocalDateTime.now().format(FMT));
            repo.insert(d);
        } catch (Exception e) {
            log.error("写入删除记录失败：table={}, recordId={}", tableName, recordId, e);
        }
    }
}
