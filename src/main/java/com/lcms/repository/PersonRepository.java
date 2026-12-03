package com.lcms.repository;

import com.lcms.model.Person;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 人员表读写（JdbcTemplate）。
 */
@Repository
public class PersonRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<Person> MAPPER = (rs, i) -> {
        Person p = new Person();
        p.setId(rs.getLong("id"));
        p.setName(rs.getString("name"));
        p.setShortName(rs.getString("short_name"));
        p.setPosition(rs.getString("position"));
        p.setRelations(rs.getString("relations"));
        p.setCode(rs.getString("code"));
        return p;
    };

    public PersonRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Person> findAll(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return jdbc.query("SELECT * FROM lcms_person ORDER BY id DESC", MAPPER);
        }
        String like = "%" + keyword.trim() + "%";
        return jdbc.query("SELECT * FROM lcms_person WHERE name LIKE ? OR short_name LIKE ? " +
                        "OR position LIKE ? ORDER BY id DESC", MAPPER, like, like, like);
    }

    public Person findById(Long id) {
        List<Person> list = jdbc.query("SELECT * FROM lcms_person WHERE id = ?", MAPPER, id);
        return list.isEmpty() ? null : list.get(0);
    }

    public int insert(Person p) {
        return jdbc.update(
                "INSERT INTO lcms_person (name, short_name, position, relations, code) VALUES (?, ?, ?, ?, ?)",
                p.getName(), p.getShortName(), p.getPosition(), p.getRelations(), p.getCode());
    }

    public int update(Person p) {
        return jdbc.update(
                "UPDATE lcms_person SET name=?, short_name=?, position=?, relations=? WHERE id=?",
                p.getName(), p.getShortName(), p.getPosition(), p.getRelations(), p.getId());
    }

    public int delete(Long id) {
        return jdbc.update("DELETE FROM lcms_person WHERE id = ?", id);
    }

    public int count() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_person", Integer.class);
        return c == null ? 0 : c;
    }

    /** 按简称 + 岗位找人（跟单员页面鉴权用） */
    public Person findByShortNameAndPosition(String shortName, String position) {
        List<Person> list = jdbc.query(
                "SELECT * FROM lcms_person WHERE short_name = ? AND position = ? ORDER BY id LIMIT 1",
                MAPPER, shortName, position);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 按简称（= 房间号）找下单员；无下单员再退回任意同简称人员。 */
    public Person findByShortName(String shortName) {
        List<Person> list = jdbc.query(
                "SELECT * FROM lcms_person WHERE short_name = ? AND position = '下单员' ORDER BY id LIMIT 1",
                MAPPER, shortName);
        if (list.isEmpty()) {
            list = jdbc.query("SELECT * FROM lcms_person WHERE short_name = ? ORDER BY id LIMIT 1", MAPPER, shortName);
        }
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 简称是否已被占用（大小写不敏感；空简称不算占用）。
     *
     * <p>不能复用 {@link #findByShortName}：它优先匹配「下单员」，会漏掩跟单员/库管占用的简称。
     */
    public boolean existsByShortName(String shortName) {
        if (shortName == null || shortName.isBlank()) {
            return false;
        }
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_person WHERE LOWER(short_name) = ?",
                Integer.class, shortName.trim().toLowerCase(java.util.Locale.ROOT));
        return c != null && c > 0;
    }

    /** 下一个短代号：现有最大代号 + 1（Excel 列名），无代号时从 A 开始。 */
    public String nextCode() {
        List<String> codes = jdbc.query(
                "SELECT code FROM lcms_person WHERE code IS NOT NULL AND code != ''",
                (rs, i) -> rs.getString(1));
        int max = 0;
        for (String c : codes) {
            int n = codeToInt(c);
            if (n > max) {
                max = n;
            }
        }
        return intToCode(max + 1);
    }

    /** Excel 列名 → 数字（A=1, Z=26, AA=27, ...） */
    static int codeToInt(String code) {
        if (code == null) {
            return 0;
        }
        int n = 0;
        for (char ch : code.trim().toUpperCase().toCharArray()) {
            if (ch < 'A' || ch > 'Z') {
                continue;
            }
            n = n * 26 + (ch - 'A' + 1);
        }
        return n;
    }

    /** 数字 → Excel 列名（1=A, 26=Z, 27=AA, ...） */
    static String intToCode(int n) {
        StringBuilder sb = new StringBuilder();
        while (n > 0) {
            n--;
            sb.append((char) ('A' + n % 26));
            n /= 26;
        }
        return sb.reverse().toString();
    }
}
