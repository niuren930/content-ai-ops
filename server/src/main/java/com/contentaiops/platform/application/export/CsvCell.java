package com.contentaiops.platform.application.export;
/** 导入错误清单与报告共用的公式前缀防护。 */
public final class CsvCell {
    /** 工具类不实例化。 */
    private CsvCell() {}
    /** 检查空白、格式控制符和全角符号，保持普通内容不变。 */
    public static String safe(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if ("\t\r\n=+-@＝＋－＠".indexOf(ch) >= 0) return "'" + value;
            if (!Character.isWhitespace(ch)
                    && !Character.isSpaceChar(ch)
                    && !Character.isISOControl(ch)
                    && Character.getType(ch) != Character.FORMAT) break;
        }
        return value;
    }
}
