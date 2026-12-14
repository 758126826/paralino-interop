#!/usr/bin/env python3
"""CodePatternDetector 的 Python 镜像测试。

本机无 kotlinc 时，用本脚本验证与 Kotlin 实现相同的规则逻辑与同一批用例
（与 CodePatternDetectorTest.kt 一一对应，改用例必须两边同步）。
镜像只复刻检测规则，不复刻 Android 绘制/协程部分；几何相邻块在镜像中
以列表相邻覆盖。运行：python3 mirror_test.py，全部通过打印 PASS 并以 0 退出。
"""
import re
import sys

CODE_KEYWORDS_ZH = [
    "验证码", "校验码", "动态码", "动态密码", "一次性密码", "一次性口令",
    "短信码", "安全码", "确认码", "登录码", "登陆码", "认证码", "授权码",
    "取件码", "提货码",
]
CODE_KEYWORD_EN = re.compile(
    r"\b(otp|one[-\s]?time(\s+(password|code|passcode))?|verification|passcode|"
    r"authentication\s+code|security\s+code|login\s+code|code)\b", re.I)
PASSWORD_LABEL = re.compile(r"(密码|口令|password|passwd|pwd)", re.I)
PASSWORD_DOTS = re.compile(r"[•●·*](?:\s*[•●·*]){3,}")
ID_CARD_CANDIDATE = re.compile(r"(?<!\d)(\d{17}[0-9Xx])(?!\d)")
DIGIT_RUN = re.compile(r"(?<!\d)\d(?:[0-9 \-]*\d)?(?!\d)")
STANDALONE_SIX = re.compile(r"(?<![\d.])(\d{6})(?![\d.])")
CODE_DIGITS = re.compile(r"(?<!\d)(\d{4,8})(?!\d)")
PASSWORD_TOKEN = re.compile(r"[A-Za-z0-9!@#$%^&*_\-]{6,}")
MONEY_PREFIX = set("¥￥$€£")
QUANTITY_SUFFIX = set("元年月日时分秒%个只件台辆套人次")
PRIORITY = ["ID_CARD", "BANK_CARD", "VERIFICATION_CODE", "PASSWORD_FIELD"]
ZERO_WIDTH = set("​‌‍﻿")


def normalize(text):
    out = []
    for ch in text:
        if "０" <= ch <= "９":
            out.append(chr(ord("0") + ord(ch) - ord("０")))
        elif "Ａ" <= ch <= "Ｚ":
            out.append(chr(ord("A") + ord(ch) - ord("Ａ")))
        elif "ａ" <= ch <= "ｚ":
            out.append(chr(ord("a") + ord(ch) - ord("ａ")))
        elif ch == "＊":
            out.append("*")
        elif ch in ZERO_WIDTH:
            continue
        else:
            out.append(ch)
    return "".join(out)


def luhn_valid(digits):
    if not digits or not digits.isdigit():
        return False
    total, double = 0, False
    for ch in reversed(digits):
        d = int(ch)
        if double:
            d *= 2
            if d > 9:
                d -= 9
        total += d
        double = not double
    return total % 10 == 0


def is_valid_id_card(c):
    if len(c) != 18:
        return False
    year, month, day = int(c[6:10]), int(c[10:12]), int(c[12:14])
    if not (1900 <= year <= 2099 and 1 <= month <= 12):
        return False
    if month == 2:
        dim = 29 if (year % 4 == 0 and year % 100 != 0) or year % 400 == 0 else 28
    elif month in (4, 6, 9, 11):
        dim = 30
    else:
        dim = 31
    if not (1 <= day <= dim):
        return False
    weights = [7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2]
    total = 0
    for i in range(17):
        if not c[i].isdigit():
            return False
        total += int(c[i]) * weights[i]
    return c[17].upper() == "10X98765432"[total % 11]


def has_code_keyword(text):
    return any(k in text for k in CODE_KEYWORDS_ZH) or bool(CODE_KEYWORD_EN.search(text))


def contains_code_digits(text, standalone_only=False):
    trimmed = text.strip()
    if standalone_only:
        compact = trimmed.replace(" ", "").replace("-", "")
        if 4 <= len(compact) <= 8 and compact.isdigit():
            return True
        if len(trimmed) > 16:
            return False
    if CODE_DIGITS.search(text):
        return True
    for m in DIGIT_RUN.finditer(text):
        digits = "".join(c for c in m.group(0) if c.isdigit())
        if 4 <= len(digits) <= 8 and (" " in m.group(0) or "-" in m.group(0)):
            return True
    return False


def looks_like_year_month(six):
    year, month = int(six[:4]), int(six[4:6])
    return 1900 <= year <= 2099 and 1 <= month <= 12


def is_standalone_six_hit(text):
    trimmed = text.strip()
    if len(trimmed) == 6 and trimmed.isdigit():
        return not looks_like_year_month(trimmed)
    if len(trimmed) > 40:
        return False
    for m in STANDALONE_SIX.finditer(text):
        if looks_like_year_month(m.group(1)):
            continue
        before = text[:m.start()].rstrip()
        if before and before[-1] in MONEY_PREFIX:
            continue
        after = text[m.end():m.end() + 1]
        if after and after in QUANTITY_SUFFIX:
            continue
        return True
    return False


def detect(texts):
    normalized = [normalize(t) for t in texts]
    hits = {}

    def hit(i, reason):
        if i not in hits or PRIORITY.index(reason) < PRIORITY.index(hits[i]):
            hits[i] = reason

    for i, text in enumerate(normalized):
        if not text.strip():
            continue
        for m in ID_CARD_CANDIDATE.finditer(text):
            if is_valid_id_card(m.group(1)):
                hit(i, "ID_CARD")
                break
        for m in DIGIT_RUN.finditer(text):
            digits = "".join(c for c in m.group(0) if c.isdigit())
            if 13 <= len(digits) <= 19 and any(c != digits[0] for c in digits) \
                    and luhn_valid(digits):
                hit(i, "BANK_CARD")
                break
        if PASSWORD_DOTS.search(text):
            hit(i, "PASSWORD_FIELD")
        if PASSWORD_LABEL.search(text):
            if any(any(c.isalpha() for c in m.group(0))
                   and any(c.isdigit() for c in m.group(0))
                   for m in PASSWORD_TOKEN.finditer(text)):
                hit(i, "PASSWORD_FIELD")
        if is_standalone_six_hit(text):
            hit(i, "VERIFICATION_CODE")

    for i, text in enumerate(normalized):
        if not has_code_keyword(text):
            continue
        if contains_code_digits(text):
            hit(i, "VERIFICATION_CODE")
        else:
            for j in (i - 1, i + 1):
                if 0 <= j < len(normalized) and \
                        contains_code_digits(normalized[j], standalone_only=True):
                    hit(j, "VERIFICATION_CODE")
    return sorted(hits.items())


CASES = [
    ("中文验证码同块", ["VERIFICATION_CODE"], ["【工商银行】您的验证码是482913，请勿泄露给他人"]),
    ("中文验证码相邻块4位", ["VERIFICATION_CODE"], ["您的验证码为", "7392"]),
    ("动态密码8位", ["VERIFICATION_CODE"], ["动态密码：12345678，5分钟内有效"]),
    ("验证码空格分组", ["VERIFICATION_CODE"], ["验证码 482 913"]),
    ("OTP英文", ["VERIFICATION_CODE"], ["Your OTP code is 8841"]),
    ("verification英文", ["VERIFICATION_CODE"], ["Verification code: 102938"]),
    ("全角数字验证码", ["VERIFICATION_CODE"], ["验证码：４８２９１３"]),
    ("独立6位整块", ["VERIFICATION_CODE"], ["482913"]),
    ("独立6位短文本", ["VERIFICATION_CODE"], ["482913 请查收"]),
    ("银行卡Luhn对(分组)", ["BANK_CARD"], ["卡号 4242 4242 4242 4242"]),
    ("银行卡Luhn对(银联样式)", ["BANK_CARD"], ["6222021234567894"]),
    ("银行卡Luhn错不打码", [], ["卡号 4242 4242 4242 4241"]),
    ("身份证校验位对", ["ID_CARD"], ["身份证号 11010519491231002X"]),
    ("身份证校验位错不打码", [], ["身份证号 110105194912310021"]),
    ("年份日期", [], ["2026年12月14日"]),
    ("年月YYYYMM", [], ["202612"]),
    ("价格", [], ["价格 ¥1299.00 元"]),
    ("金额6位带小数", [], ["金额 123456.78"]),
    ("货币符号6位", [], ["¥123456"]),
    ("电话11位", [], ["电话 13800138000"]),
    ("电话分组", [], ["138 0013 8000"]),
    ("房间号4位无语境", [], ["房间 1208"]),
    ("普通文本无数字", [], ["今天天气不错，适合出门散步"]),
    ("空输入", [], []),
    ("密码圆点", ["PASSWORD_FIELD"], ["密码 ••••••••"]),
    ("密码星号英文标签", ["PASSWORD_FIELD"], ["Password: ********"]),
    ("密码标签加口令串", ["PASSWORD_FIELD"], ["密码 Abc12345"]),
    ("仅密码标签无口令", [], ["请输入密码"]),
]


def main():
    failed = 0
    for name, expected, texts in CASES:
        actual = [reason for _, reason in detect(texts)]
        if actual == expected:
            print(f"ok - {name}")
        else:
            failed += 1
            print(f"FAIL - {name}: 期望 {expected} 实际 {actual} 输入={texts}")
    if failed:
        print(f"FAILED: {failed}/{len(CASES)} 个用例失败")
        return 1
    print(f"PASS: {len(CASES)} 个用例全部通过（区域外扩用例仅 Kotlin 版，镜像不复刻矩形）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
