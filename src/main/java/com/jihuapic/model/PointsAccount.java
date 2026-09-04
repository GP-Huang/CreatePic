package com.jihuapic.model;

/**
 * 积分账户 + 签到信息
 */
public class PointsAccount {
    private int points = 100;
    private int streak = 0;
    private String lastCheckinDate;   // yyyy-MM-dd，空表示从未签到
    private int totalGenerated = 0;

    public int getPoints() { return points; }
    public void setPoints(int points) { this.points = points; }

    public int getStreak() { return streak; }
    public void setStreak(int streak) { this.streak = streak; }

    public String getLastCheckinDate() { return lastCheckinDate; }
    public void setLastCheckinDate(String lastCheckinDate) { this.lastCheckinDate = lastCheckinDate; }

    public int getTotalGenerated() { return totalGenerated; }
    public void setTotalGenerated(int totalGenerated) { this.totalGenerated = totalGenerated; }
}
