package com.database.shangcheng;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 品牌表读写（JdbcTemplate）。品牌按商城(market)隔离。
 */
@Repository
public class BrandRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<Brand> MAPPER = (rs, i) -> {
        Brand b = new Brand();
        b.setId(rs.getLong("id"));
        b.setMarket(rs.getString("market"));
        b.setLogo(rs.getString("logo"));
        return b;
    };

    public BrandRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int insert(Brand b) {
        return jdbc.update("INSERT INTO brand (market, logo) VALUES (?, ?)", b.getMarket(), b.getLogo());
    }

    public List<Brand> findByMarket(String market) {
        return jdbc.query("SELECT * FROM brand WHERE market = ? ORDER BY id", MAPPER, market);
    }

    public Brand findByMarketAndLogo(String market, String logo) {
        List<Brand> list = jdbc.query("SELECT * FROM brand WHERE market = ? AND logo = ?", MAPPER, market, logo);
        return list.isEmpty() ? null : list.get(0);
    }

    public int deleteByMarketAndLogo(String market, String logo) {
        return jdbc.update("DELETE FROM brand WHERE market = ? AND logo = ?", market, logo);
    }
}
