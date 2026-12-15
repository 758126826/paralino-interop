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
PASSWORD_LABEL = re.compile(r"(密码|口令|password|passwd|pwd|\bpin\b)", re.I)
BANK_CARD_LABEL = re.compile(
    r"(银行卡|借记卡|信用卡号|卡号|账号|账户号|bank\s*card|card\s*(no|number))", re.I)
ID_CARD_LABEL = re.compile(r"(身份证|证件号|证件号码|id\s*card)", re.I)
PHONE_LABEL = re.compile(r"(手机号|手机号码|联系电话|联系方式|电话|座机|mobile|phone|tel)", re.I)
FINANCE_KEYWORDS = [
    "余额", "存款", "存单", "活期", "总资产", "净资产", "资产", "负债",
    "可用金额", "账户金额", "金额", "可用额度", "信用额度", "额度",
    "贷款余额", "欠款", "待还", "理财", "零钱", "花呗", "借呗",
    "工资", "市值", "持仓", "存入", "转入金额", "转出金额",
]
LANDLINE = re.compile(r"(?<!\d)0\d{2,3}[- ]\d{7,8}(?!\d)")
HOTLINE = re.compile(r"(?<!\d)(?:400|800)(?:[- ]?\d{3})(?:[- ]?\d{4})(?!\d)")
MASKED_PHONE = re.compile(r"(?<!\d)1[3-9]\d[*•·]{2,}\d{4}(?!\d)")
AMOUNT_TOKEN = re.compile(
    r"(?<![\d.])(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d{1,2}))?\s*(万|亿)?\s*(元|块)?(?![\d.])")
CURRENCY_AMOUNT = re.compile(
    r"[¥￥$€£]\s*(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d{1,2}))?\s*(万|亿)?")
STANDALONE_AMOUNT = re.compile(
    r"^[¥￥$€£]?\s*(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?\s*(?:万|亿)?\s*(?:元|块)?$")
ALNUM_TOKEN = re.compile(r"(?<![A-Za-z0-9])([A-Za-z0-9]{4,8})(?![A-Za-z0-9])")
PASSWORD_DOTS = re.compile(r"[•●·*](?:\s*[•●·*]){3,}")
ID_CARD_CANDIDATE = re.compile(r"(?<!\d)(\d{17}[0-9Xx])(?!\d)")
DIGIT_RUN = re.compile(r"(?<!\d)\d(?:[0-9 \-]*\d)?(?!\d)")
STANDALONE_SIX = re.compile(r"(?<![\d.])(\d{6})(?![\d.])")
CODE_DIGITS = re.compile(r"(?<!\d)(\d{4,8})(?!\d)")
PASSWORD_TOKEN = re.compile(r"[A-Za-z0-9!@#$%^&*_\-]{6,}")
MONEY_PREFIX = set("¥￥$€£")
QUANTITY_SUFFIX = set("元年月日时分秒%个只件台辆套人次")
PRIORITY = ["ID_CARD", "BANK_CARD", "PHONE_NUMBER", "VERIFICATION_CODE",
            "MONEY_AMOUNT", "PASSWORD_FIELD"]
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
        elif ch == "＋":
            out.append("+")
        elif ch == "，":
            out.append(",")
        elif ch == "．":
            out.append(".")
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


def has_finance_keyword(text):
    return any(k in text for k in FINANCE_KEYWORDS)


def is_mobile_digits(digits):
    if len(digits) == 11:
        national = digits
    elif len(digits) == 13 and digits.startswith("86"):
        national = digits[2:]
    elif len(digits) == 15 and digits.startswith("0086"):
        national = digits[4:]
    else:
        return False
    return national[0] == "1" and national[1] in "3456789"


def digit_runs(text):
    return ["".join(c for c in m.group(0) if c.isdigit())
            for m in DIGIT_RUN.finditer(text)]


def contains_phone_shape(text):
    if MASKED_PHONE.search(text) or LANDLINE.search(text) or HOTLINE.search(text):
        return True
    return any(is_mobile_digits(d) for d in digit_runs(text))


def contains_phone_digits(text):
    return any(7 <= len(d) <= 15 for d in digit_runs(text))


def is_standalone_phone_digits(text):
    trimmed = text.strip()
    if not trimmed or len(trimmed) > 24:
        return False
    if not all(c.isdigit() or c in " -+" for c in trimmed):
        return False
    return 7 <= sum(c.isdigit() for c in trimmed) <= 15


def amount_value(int_part, unit):
    try:
        base = float(int_part.replace(",", ""))
    except ValueError:
        return None
    if unit == "万":
        return base * 10000.0
    if unit == "亿":
        return base * 100000000.0
    return base


def contains_money_amount(text):
    if has_finance_keyword(text):
        if re.search(r"[*•·]{2,}", text):
            return True
        for m in AMOUNT_TOKEN.finditer(text):
            after = text[m.end():m.end() + 1]
            if after and after in "%年月日天个次":
                continue
            return True
        return False
    for m in CURRENCY_AMOUNT.finditer(text):
        value = amount_value(m.group(1), m.group(3))
        if value is not None and (value >= 10000.0 or "," in m.group(1)):
            return True
    for m in AMOUNT_TOKEN.finditer(text):
        int_part = m.group(1)
        value = amount_value(int_part, m.group(3))
        if value is None:
            continue
        if m.group(4) and value >= 10000.0:
            return True
        if "," in int_part and m.group(2) and value >= 10000.0:
            return True
    return False


def contains_alnum_code(text):
    return any(any(c.isalpha() for c in m.group(1))
               and any(c.isdigit() for c in m.group(1))
               for m in ALNUM_TOKEN.finditer(text))


def is_standalone_alnum_code(text):
    trimmed = text.strip()
    return (4 <= len(trimmed) <= 8 and trimmed.isalnum()
            and any(c.isalpha() for c in trimmed)
            and any(c.isdigit() for c in trimmed))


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
        if ID_CARD_LABEL.search(text):
            if any(len(d) in (15, 18) for d in digit_runs(text)) \
                    or ID_CARD_CANDIDATE.search(text):
                hit(i, "ID_CARD")
        bank_label = bool(BANK_CARD_LABEL.search(text))
        for m in DIGIT_RUN.finditer(text):
            digits = "".join(c for c in m.group(0) if c.isdigit())
            if 13 <= len(digits) <= 19 and any(c != digits[0] for c in digits) \
                    and (luhn_valid(digits) or bank_label):
                hit(i, "BANK_CARD")
                break
        if contains_phone_shape(text):
            hit(i, "PHONE_NUMBER")
        if contains_money_amount(text):
            hit(i, "MONEY_AMOUNT")
        if PASSWORD_DOTS.search(text):
            hit(i, "PASSWORD_FIELD")
        if PASSWORD_LABEL.search(text):
            if any(any(c.isalpha() for c in m.group(0))
                   and any(c.isdigit() for c in m.group(0))
                   for m in PASSWORD_TOKEN.finditer(text)) \
                    or CODE_DIGITS.search(text):
                hit(i, "PASSWORD_FIELD")
        if is_standalone_six_hit(text):
            hit(i, "VERIFICATION_CODE")

    for i, text in enumerate(normalized):
        if not has_code_keyword(text):
            continue
        if contains_code_digits(text) or contains_alnum_code(text):
            hit(i, "VERIFICATION_CODE")
        else:
            for j in (i - 1, i + 1):
                if 0 <= j < len(normalized) and \
                        (contains_code_digits(normalized[j], standalone_only=True)
                         or is_standalone_alnum_code(normalized[j])):
                    hit(j, "VERIFICATION_CODE")

    for i, text in enumerate(normalized):
        if PHONE_LABEL.search(text) and not contains_phone_shape(text):
            if contains_phone_digits(text):
                hit(i, "PHONE_NUMBER")
            else:
                for j in (i - 1, i + 1):
                    if 0 <= j < len(normalized) and \
                            is_standalone_phone_digits(normalized[j]):
                        hit(j, "PHONE_NUMBER")
        if has_finance_keyword(text) and not contains_money_amount(text):
            for j in (i - 1, i + 1):
                if 0 <= j < len(normalized) and \
                        STANDALONE_AMOUNT.match(normalized[j].strip()):
                    hit(j, "MONEY_AMOUNT")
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
    ("银行卡语境Luhn错也打码", ["BANK_CARD"], ["卡号 4242 4242 4242 4241"]),
    ("无语境Luhn错不打码", [], ["4242 4242 4242 4241"]),
    ("身份证校验位对", ["ID_CARD"], ["身份证号 11010519491231002X"]),
    ("身份证语境校验位错也打码", ["ID_CARD"], ["身份证号 110105194912310021"]),
    ("无语境身份证校验位错不打码", [], ["110105194912310021"]),
    ("年份日期", [], ["2026年12月14日"]),
    ("年月YYYYMM", [], ["202612"]),
    ("价格", [], ["价格 ¥1299.00 元"]),
    ("金额语境6位带小数", ["MONEY_AMOUNT"], ["金额 123456.78"]),
    ("货币符号大额", ["MONEY_AMOUNT"], ["¥123456"]),
    ("电话11位", ["PHONE_NUMBER"], ["电话 13800138000"]),
    ("电话分组", ["PHONE_NUMBER"], ["138 0013 8000"]),
    ("房间号4位无语境", [], ["房间 1208"]),
    ("普通文本无数字", [], ["今天天气不错，适合出门散步"]),
    ("空输入", [], []),
    ("密码圆点", ["PASSWORD_FIELD"], ["密码 ••••••••"]),
    ("密码星号英文标签", ["PASSWORD_FIELD"], ["Password: ********"]),
    ("密码标签加口令串", ["PASSWORD_FIELD"], ["密码 Abc12345"]),
    ("仅密码标签无口令", [], ["请输入密码"]),
    ("手机号带国家码", ["PHONE_NUMBER"], ["+86 138-0013-8000"]),
    ("座机区号", ["PHONE_NUMBER"], ["座机 010-87654321"]),
    ("脱敏手机号", ["PHONE_NUMBER"], ["138****8000"]),
    ("电话标签相邻块", ["PHONE_NUMBER"], ["联系电话", "87654321"]),
    ("非手机号11位", [], ["编号 12345678901"]),
    ("余额相邻块金额", ["MONEY_AMOUNT"], ["账户余额", "12,345.67"]),
    ("存款万元", ["MONEY_AMOUNT"], ["定期存款 50万元"]),
    ("总资产逗号金额", ["MONEY_AMOUNT"], ["总资产 ¥1,234,567.89"]),
    ("余额脱敏星号", ["MONEY_AMOUNT"], ["账户余额 ****"]),
    ("大额元单位", ["MONEY_AMOUNT"], ["房价 500万元"]),
    ("小额售价", [], ["售价 99 元"]),
    ("余额宝年化率", [], ["余额宝7日年化收益率1.85%"]),
    ("字母数字混合验证码", ["VERIFICATION_CODE"], ["验证码 Ab3d9F，5分钟内有效"]),
    ("支付密码PIN", ["PASSWORD_FIELD"], ["支付密码 1234"]),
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
