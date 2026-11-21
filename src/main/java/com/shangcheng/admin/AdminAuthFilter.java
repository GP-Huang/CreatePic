package com.shangcheng.admin;

import com.xgcp.XgcpAuthController;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 保护 shangcheng 相关内容：/shangcheng/**（页面）和 /api/dxt/**（接口）都要求管理员已登录。
 * 未登录时：接口返回 401，页面重定向到管理后台。
 */
@Component
public class AdminAuthFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String uri = request.getRequestURI();
        boolean protect = uri.startsWith("/shangcheng/") || uri.startsWith("/api/dxt/") || uri.startsWith("/api/fsg/")
                || uri.startsWith("/api/zds/") || uri.startsWith("/api/bps/");
        if (!protect) {
            filterChain.doFilter(request, response);
            return;
        }

        HttpSession session = request.getSession(false);
        if (AdminAuthController.isAdmin(session)) {
            filterChain.doFilter(request, response);
            return;
        }
        // 选品后台（/xgcp.html，口令 XGCP_PASSWORD）：只放行 BPS 商城页面与接口
        if (XgcpAuthController.allowed(session)
                && (uri.startsWith("/api/bps/") || uri.startsWith("/shangcheng/bps"))) {
            filterChain.doFilter(request, response);
            return;
        }

        if (uri.startsWith("/api/")) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"error\":\"需要管理员登录\"}");
        } else {
            response.sendRedirect("/lcms/roomctrl.html?needAdmin=1");
        }
    }
}
