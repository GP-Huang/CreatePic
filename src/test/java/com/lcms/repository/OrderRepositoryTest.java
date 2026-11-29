package com.lcms.repository;

import com.lcms.config.LcmsSchema;
import com.lcms.model.Order;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OrderRepositoryTest {

    @TempDir
    Path tempDir;

    private OrderRepository repo;
    private StatusRepository statusRepo;

    @BeforeEach
    void setUp() throws Exception {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + tempDir.resolve("test.db").toAbsolutePath());
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        new LcmsSchema(jdbc, new AccountRepository(jdbc)).init();
        repo = new OrderRepository(jdbc);
        statusRepo = new StatusRepository(jdbc);
    }

    private Integer statusId(String name) {
        Long id = statusRepo.findIdByName(name);
        return id == null ? null : id.intValue();
    }

    private Order order(String orderNo, Long accountId, String status, String payer) {
        Order o = new Order();
        o.setOrderNo(orderNo);
        o.setAccountId(accountId);
        o.setStatus(status);
        o.setStatusId(statusId(status));
        o.setPayer(payer);
        o.setExpressNo("EX" + orderNo);
        o.setFollower("小王");
        return o;
    }

    @Test
    void insertAutoFillsOrderTime() {
        repo.insert(order("o1", 1L, "已跟单", "hgp"));
        List<Order> all = repo.findAll(null, null, null);
        assertThat(all).hasSize(1);
        assertThat(all.get(0).getOrderTime()).isNotBlank();
    }

    @Test
    void insertKeepsExplicitOrderTime() {
        Order o = order("o1", 1L, "已跟单", "hgp");
        o.setOrderTime("2026-10-24 10:00:00");
        repo.insert(o);
        assertThat(repo.findAll(null, null, null).get(0).getOrderTime()).isEqualTo("2026-10-24 10:00:00");
    }

    @Test
    void findAllFiltersByKeywordStatusAccount() {
        repo.insert(order("o1", 1L, "已跟单", "hgp"));
        repo.insert(order("o2", 1L, "直下商品", "小李"));
        repo.insert(order("o3", 2L, "已跟单", "hgp"));

        assertThat(repo.findAll("o1", null, null)).hasSize(1);
        assertThat(repo.findAll(null, statusId("直下商品"), null)).hasSize(1);
        assertThat(repo.findAll(null, null, 1L)).hasSize(2);
        assertThat(repo.findAll("hgp", null, null)).hasSize(2); // payer 命中
    }

    @Test
    void countByStatusGroups() {
        repo.insert(order("o1", 1L, "已跟单", "hgp"));
        repo.insert(order("o2", 1L, "已跟单", "hgp"));
        repo.insert(order("o3", 2L, "直下商品", "hgp"));
        Map<String, Integer> m = repo.countByStatus();
        assertThat(m.get("已跟单")).isEqualTo(2);
        assertThat(m.get("直下商品")).isEqualTo(1);
    }

    @Test
    void countTodayMatchesTodayOnly() {
        Order today = order("o1", 1L, "已跟单", "hgp");
        today.setOrderTime(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        repo.insert(today);

        Order past = order("o2", 1L, "已跟单", "hgp");
        past.setOrderTime("2000-01-01 00:00:00");
        repo.insert(past);

        assertThat(repo.countToday()).isEqualTo(1);
    }
}
