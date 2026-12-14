"""管理端主题计算样式断言。

需要本机已安装 playwright python 包与 chromium，并有运行中的管理端预览：
    npm --prefix yunxi-admin-web run check:theme:ui
默认访问 http://localhost:5174/admin/，可用 --url 覆盖。
"""

import argparse
import os
import sys
import urllib.request

from playwright.sync_api import sync_playwright

failures = []


def check(name, condition, detail=""):
    status = "PASS" if condition else "FAIL"
    print(f"[{status}] {name}" + (f" — {detail}" if detail else ""))
    if not condition:
        failures.append(name)


def wait_server(url, timeout=15):
    import time

    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            urllib.request.urlopen(url, timeout=2)
            return True
        except Exception:
            time.sleep(0.5)
    return False


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://localhost:5174/admin/")
    parser.add_argument("--user", default=os.environ.get("YUNXI_ADMIN_USER", "admin"))
    parser.add_argument("--password", default=os.environ.get("YUNXI_ADMIN_PASSWORD", "yunxi-dev-pass"))
    args = parser.parse_args()

    if not wait_server(args.url):
        print(f"预览服务未就绪: {args.url}，请先执行 npm run preview 或 start-web.ps1")
        return 2

    errors = []
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(headless=True)
        page = browser.new_page(viewport={"width": 1440, "height": 900})
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto(args.url, wait_until="networkidle")

        login_button = page.locator(".login-submit")
        check(
            "禁用主按钮不显示渐变/光晕",
            page.evaluate(
                """() => { const s = getComputedStyle(document.querySelector('.login-submit'));
                    return s.backgroundImage === 'none' && s.boxShadow === 'none' && document.querySelector('.login-submit').disabled; }"""
            ),
        )

        page.locator('input[autocomplete="username"]').fill(args.user)
        page.locator('input[autocomplete="current-password"]').fill(args.password)
        page.get_by_role("button", name="登录", exact=True).click()
        try:
            page.wait_for_selector(".admin-shell", state="visible", timeout=8000)
        except Exception:
            alerts = page.locator(".el-message, .el-alert").all_text_contents()
            print("登录失败，请检查后端是否运行及 dev 口令是否正确：" + " | ".join(alerts))
            return 2
        page.wait_for_timeout(1000)

        def nav(label):
            page.locator(".admin-menu .el-menu-item", has_text=label).first.click()
            page.wait_for_timeout(1200)

        theme = page.evaluate(
            """() => ({
                primary: getComputedStyle(document.documentElement).getPropertyValue('--el-color-primary').trim(),
                panel: getComputedStyle(document.querySelector('.content-panel')).borderRadius,
                table: getComputedStyle(document.querySelector('.el-table')).borderRadius,
                titleBar: getComputedStyle(document.querySelector('.page-head h2'), '::before').backgroundImage,
                pageTransform: getComputedStyle(document.querySelector('.page')).transform,
            })"""
        )
        check("主题色变量生效", theme["primary"] == "#2f7dff", theme["primary"])
        check("内容面板圆角", theme["panel"] == "16px", theme["panel"])
        check("表格圆角", theme["table"] == "12px", theme["table"])
        check("标题渐变指示条", "linear-gradient" in theme["titleBar"])
        check("页面无 transform（fixed 遮罩包含块回归）", theme["pageTransform"] == "none", theme["pageTransform"])

        nav("模型目录")
        primary = page.evaluate(
            """() => { const s = getComputedStyle(document.querySelector('.head-actions .el-button--primary'));
                return { image: s.backgroundImage, shadow: s.boxShadow }; }"""
        )
        check("可用主按钮渐变与光晕", "linear-gradient" in primary["image"] and primary["shadow"] != "none")

        nav("管理审计")
        button = page.evaluate(
            """() => { const s = getComputedStyle(document.querySelector('.page-head .el-button'));
                return { bg: s.backgroundColor, border: s.borderColor }; }"""
        )
        check("默认按钮白底与自定义边框", button["bg"] == "rgb(255, 255, 255)" and button["border"] == "rgb(216, 226, 240)", str(button))
        page.hover(".page-head .el-button")
        page.wait_for_timeout(300)
        hover = page.evaluate(
            """() => { const s = getComputedStyle(document.querySelector('.page-head .el-button'));
                return { border: s.borderColor, shadow: s.boxShadow, transform: s.transform }; }"""
        )
        check(
            "默认按钮 hover 蓝边/抬升/阴影",
            hover["border"] == "rgb(169, 197, 245)" and hover["shadow"] != "none" and "-1" in hover["transform"],
            str(hover),
        )
        filters = page.evaluate(
            """() => [...document.querySelectorAll('.filters > *')].map(e => {
                const b = e.getBoundingClientRect(); return { y: Math.round(b.y), w: Math.round(b.width) }; })"""
        )
        check(
            "筛选条单行等宽",
            len(filters) >= 2 and len({item["y"] for item in filters}) == 1 and max(item["w"] for item in filters) <= 320,
            str(filters),
        )

        nav("调度执行记录")
        tags = page.evaluate(
            """() => [...document.querySelectorAll('.summary .el-tag')].slice(0, 3).map(e => {
                const s = getComputedStyle(e); return { bg: s.backgroundColor, border: s.borderColor, color: s.color }; })"""
        )
        check(
            "effect=plain 标签白底彩边",
            bool(tags)
            and all(
                tag["bg"] == "rgb(255, 255, 255)"
                and tag["border"] not in ("rgba(0, 0, 0, 0)", "transparent")
                and tag["color"] not in ("rgba(0, 0, 0, 0)", "transparent")
                for tag in tags
            ),
            str(tags),
        )

        nav("租户模型绑定")
        page.get_by_role("button", name="新增绑定").first.click()
        page.wait_for_selector(".el-dialog", state="visible")
        page.wait_for_timeout(400)
        overlay = page.evaluate(
            """() => { const b = document.querySelector('.el-overlay').getBoundingClientRect();
                return { x: b.x, y: b.y, w: b.width, h: b.height }; }"""
        )
        check("弹窗遮罩覆盖视口", overlay == {"x": 0, "y": 0, "w": 1440, "h": 900}, str(overlay))
        page.keyboard.press("Escape")
        page.wait_for_timeout(300)

        page.set_viewport_size({"width": 640, "height": 900})
        nav("应用管理")
        page.wait_for_timeout(400)
        narrow = page.evaluate(
            """() => { const p = document.querySelector('.content-panel'), t = document.querySelector('.el-table');
                return { minWidth: getComputedStyle(t).minWidth, panelScroll: p.scrollWidth > p.clientWidth,
                         pageOverflow: document.documentElement.scrollWidth > window.innerWidth }; }"""
        )
        check(
            "窄屏表格横向滚动而非裁切",
            narrow["minWidth"] == "680px" and narrow["panelScroll"] and not narrow["pageOverflow"],
            str(narrow),
        )
        check("无未捕获脚本错误", not errors, "; ".join(errors))
        browser.close()

    if failures:
        print(f"主题计算样式 FAIL ({len(failures)}): " + ", ".join(failures))
        return 1
    print("主题计算样式 PASS: 全部断言通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
