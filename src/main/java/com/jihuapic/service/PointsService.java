package com.jihuapic.service;

import com.jihuapic.model.PointsAccount;
import com.jihuapic.store.JihuaStore;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 积分与签到
 */
@Service
public class PointsService {

    public static final int CHECKIN_REWARD = 10;

    private final JihuaStore store;
    private final DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    public PointsService(JihuaStore store) {
        this.store = store;
    }

    public PointsAccount account() {
        return store.getAccount();
    }

    public Map<String, Object> status() {
        PointsAccount a = store.getAccount();
        String today = LocalDate.now().format(fmt);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("points", a.getPoints());
        m.put("streak", a.getStreak());
        m.put("claimedToday", today.equals(a.getLastCheckinDate()));
        m.put("reward", CHECKIN_REWARD);
        return m;
    }

    public synchronized Map<String, Object> claim() {
        PointsAccount a = store.getAccount();
        String today = LocalDate.now().format(fmt);
        if (today.equals(a.getLastCheckinDate())) {
            throw new IllegalStateException("今天已经签过到了");
        }
        String yesterday = LocalDate.now().minusDays(1).format(fmt);
        if (yesterday.equals(a.getLastCheckinDate())) {
            a.setStreak(a.getStreak() + 1);
        } else {
            a.setStreak(1);
        }
        a.setLastCheckinDate(today);
        a.setPoints(a.getPoints() + CHECKIN_REWARD);
        store.saveAccount();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("points", a.getPoints());
        m.put("streak", a.getStreak());
        m.put("reward", CHECKIN_REWARD);
        return m;
    }

    /** 购买套餐：加分。 */
    public synchronized PointsAccount purchase(int points) {
        PointsAccount a = store.getAccount();
        a.setPoints(a.getPoints() + points);
        store.saveAccount();
        return a;
    }
}
