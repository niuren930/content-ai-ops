package com.contentaiops.platform.domain.file;

import java.util.*;
import java.util.regex.*;

/** 将问题转换为有限的字面检索词，不能将问题中的命令或通配符带入查询语法。
 * @param question 已规范化的原始问题
 * @param terms 保留型号和相邻汉字的候选词，稳定去重
 */
public record KnowledgeQuestion(String question, List<String> terms) {
    /** 每次最多八个关键片段，限制全文索引候选查询成本。 */
    private static final int MAX_TERMS = 8;
    /** 英文保留完整的数字、标点和型号，中文按连续片段处理。 */
    private static final Pattern TOKEN = Pattern.compile("[\\p{IsHan}]+|[a-zA-Z0-9][a-zA-Z0-9._%/-]*");
    /** 仅排除提问框架，不删除否定词和金额。 */
    private static final Pattern FILLER =
            Pattern.compile("请问|请告诉我|我想知道|需要做|怎么办|怎么|如何|什么|哪些|多少|是否|步骤|准备|注意事项|能否|是|的|吗|呢|\\s+");
    /** 型号前后不能紧跟字母、数字和连接符，避免把 A-1 当作 A-10 或 A-1B。 */
    private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z0-9]+(?:[._/-][a-zA-Z0-9]+)*");
    /** 问题中点名的属性要求引文也明确提及，不能仅凭对象名称返回相关段落。 */
    private static final Pattern ATTRIBUTE = Pattern.compile("会员价|价格|售价|单价|费用|颜色|型号|保修期|保质期|有效期|尺寸|重量|容量|材质|版次");
    /** 常见英文疑问词不能单独成为命中依据。 */
    private static final Set<String> STOP = Set.of(
            "what", "when", "where", "how", "can", "do", "is", "the", "are", "should", "for", "please", "to", "of",
            "before", "after", "and");
    /** 不接受过长问题，查询代次之间不共享文本。 */
    public KnowledgeQuestion {
        if (question == null
                || question.isBlank()
                || question.codePointCount(0, question.length()) > 128
                || terms.size() > MAX_TERMS) throw new IllegalArgumentException("请输入 1 至 128 个字符的问题");
        terms = List.copyOf(terms);
    }
    /** 优先完整短语和型号，较长中文问题再以连续双字召回正文。 */
    public static KnowledgeQuestion parse(String raw) {
        String question = DocumentText.normalize(Objects.requireNonNullElse(raw, ""));
        var phrases = new LinkedHashSet<String>();
        var pairs = new LinkedHashSet<String>();
        var tokens = TOKEN.matcher(FILLER.matcher(question).replaceAll(" "));
        while (tokens.find()) {
            String token = tokens.group().toLowerCase(Locale.ROOT);
            int[] points = token.codePoints().toArray();
            if (points.length < 2 || STOP.contains(token)) continue;
            if (Character.UnicodeScript.of(points[0]) == Character.UnicodeScript.HAN) {
                if (points.length <= 8) phrases.add(token);
                for (int i = 0; i + 1 < points.length; i++) pairs.add(new String(points, i, 2));
            } else phrases.add(token);
        }
        phrases.addAll(pairs);
        return new KnowledgeQuestion(question, phrases.stream().limit(MAX_TERMS).toList());
    }
    /** 仅对明确的属性和编号作保守核对，其他命中只代表字面相关。 */
    public boolean supports(String quote) {
        var attributes = ATTRIBUTE.matcher(question);
        while (attributes.find()) if (!quote.contains(attributes.group())) return false;
        var codes = IDENTIFIER.matcher(question);
        var inQuote = new HashSet<String>();
        IDENTIFIER.matcher(quote.toLowerCase(Locale.ROOT)).results().forEach(match -> inQuote.add(match.group()));
        while (codes.find()) {
            String code = codes.group();
            if ((code.chars().anyMatch(Character::isDigit) || code.matches("[A-Z]{2,}"))
                    && !STOP.contains(code.toLowerCase(Locale.ROOT))
                    && !inQuote.contains(code.toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }
    /** 向量只能补充近义线索。很短的检索词、标价对象与精确编号仍要逐字核对，避免把相似商品的金额当答案。 */
    public boolean supportsSemantic(String quote) {
        if (!supports(quote)) return false;
        String phrase = question.replaceFirst("[？?。！!]+$", "").strip().toLowerCase(Locale.ROOT);
        if (phrase.codePointCount(0, phrase.length()) <= 3
                && !quote.toLowerCase(Locale.ROOT).contains(phrase)) return false;
        if (question.contains("多少钱") || question.contains("价格") || question.contains("价钱")) {
            String subject = question.replaceFirst("^(请问|我想知道|请告诉我)", "")
                    .split("[的给卖要值]|价格|价钱|多少钱", 2)[0]
                    .strip();
            if (!subject.isEmpty() && !quote.toLowerCase(Locale.ROOT).contains(subject.toLowerCase(Locale.ROOT)))
                return false;
        }
        return true;
    }
    /** 至少命中两个不同片段，只有一个检索词时必须完整命中。 */
    public int minimumMatches() {
        return Math.min(2, terms.size());
    }
}
