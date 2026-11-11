package com.shangcheng.service;

// 已移除：原先这里有一个「每 2 小时探测平台登录态」的定时任务（PlatformLoginCheckScheduler）。
// 按需求收口：不做自动巡检、不做自动登录；报单时若平台未登录，由 ReportService 直接返回
// 「商城平台未登录：xxx；请先到商城页登录后重试」给前端提示客户人工登录即可。
// 本文件可安全删除（此处仅保留包声明占位）。

