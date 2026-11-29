package com.lcms.repository;

import com.lcms.config.LcmsSchema;
import com.lcms.model.Account;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AccountRepositoryTest {

    @TempDir
    Path tempDir;

    private AccountRepository repo;

    @BeforeEach
    void setUp() throws Exception {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + tempDir.resolve("test.db").toAbsolutePath());
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        repo = new AccountRepository(jdbc);
        new LcmsSchema(jdbc, repo).init();
    }

    private Account acc(String douyinNo, String phone, String email, String user) {
        Account a = new Account();
        a.setDouyinNo(douyinNo);
        a.setPhone(phone);
        a.setEmail(email);
        a.setUser(user);
        a.setAccountSource("来源A");
        return a;
    }

    @Test
    void insertSetsInsDate() {
        repo.insert(acc("d1", "13800138000", "a@b.com", "hgp"));
        List<Account> all = repo.findAll(null);
        assertThat(all).hasSize(1);
        assertThat(all.get(0).getInsDate()).isNotBlank();
        assertThat(all.get(0).getId()).isNotNull();
    }

    @Test
    void findAllKeywordSearches() {
        repo.insert(acc("d1", "13800138000", "a@b.com", "hgp"));
        repo.insert(acc("d2", "13900139000", "c@d.com", "xg"));

        assertThat(repo.findAll("d1")).hasSize(1);
        assertThat(repo.findAll("13800138000")).hasSize(1);
        assertThat(repo.findAll("xg")).hasSize(1);
        assertThat(repo.findAll("a@b.com")).hasSize(1);
        assertThat(repo.findAll(null)).hasSize(2);
        assertThat(repo.findAll("")).hasSize(2);
    }

    @Test
    void updateModifiesFields() {
        repo.insert(acc("d1", "13800138000", "a@b.com", "hgp"));
        Account a = repo.findAll(null).get(0);
        a.setPhone("999");
        a.setUser("xg");
        repo.update(a);

        Account updated = repo.findById(a.getId());
        assertThat(updated.getPhone()).isEqualTo("999");
        assertThat(updated.getUser()).isEqualTo("xg");
        assertThat(updated.getModDate()).isNotBlank();
    }

    @Test
    void deleteAndCount() {
        repo.insert(acc("d1", "13800138000", "a@b.com", "hgp"));
        assertThat(repo.count()).isEqualTo(1);
        Account a = repo.findAll(null).get(0);
        repo.delete(a.getId());
        assertThat(repo.count()).isEqualTo(0);
        assertThat(repo.findById(a.getId())).isNull();
    }
}
