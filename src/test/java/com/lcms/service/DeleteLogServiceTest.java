package com.lcms.service;

import com.lcms.model.Account;
import com.lcms.model.DeletedRecord;
import com.lcms.repository.DeletedRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class DeleteLogServiceTest {

    @Mock
    private DeletedRecordRepository repo;

    private DeleteLogService service;

    @BeforeEach
    void setUp() {
        service = new DeleteLogService(repo);
    }

    @Test
    void logSerializesAndInserts() {
        Account a = new Account();
        a.setId(99L);
        a.setDouyinNo("d1");
        a.setEmail("a@b.com");

        service.log("account", 99L, a);

        ArgumentCaptor<DeletedRecord> cap = ArgumentCaptor.forClass(DeletedRecord.class);
        verify(repo).insert(cap.capture());
        DeletedRecord d = cap.getValue();
        assertThat(d.getTableName()).isEqualTo("account");
        assertThat(d.getRecordId()).isEqualTo(99L);
        assertThat(d.getData()).contains("\"douyinNo\":\"d1\"").contains("\"id\":99");
        assertThat(d.getDeletedAt()).isNotBlank();
    }

    @Test
    void logSwallowsInsertFailure() {
        doThrow(new RuntimeException("db down")).when(repo).insert(any());
        Account a = new Account();
        a.setDouyinNo("d1");
        assertThatCode(() -> service.log("account", 1L, a)).doesNotThrowAnyException();
    }
}
