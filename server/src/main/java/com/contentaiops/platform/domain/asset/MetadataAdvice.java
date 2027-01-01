package com.contentaiops.platform.domain.asset;

import java.util.*;
import java.util.regex.*;

/** 生成器只能选择原文句子、原文关键词及可选类型，不能修改版本或产生许可结论。 */
public final class MetadataAdvice {
    /** 固定取规范化正文前缀，避免任意大小输入。 */
    public static final int INPUT_LIMIT = 4000;
    /** 限制提示中的句子数量。 */
    public static final int MAX_SENTENCES = 40;
    /** 约束单句为摘要候选，同时保留原文位置。 */
    private static final Pattern SENTENCE = Pattern.compile("[^。！？!?；;]{1,240}[。！？!?；;]?|[。！？!?；;]");
    /** 规则模式只选择明确的词组或型号，中文不猜测分词。 */
    private static final Pattern TERM = Pattern.compile("[\\p{IsHan}]{2,12}|[a-zA-Z][a-zA-Z0-9._-]{2,31}");
    /** 统一的资料类型候选，工作空间配置可以覆盖或禁用预设。 */
    private static final Map<String, String> TYPES = Map.of(
            "document",
            "普通文档",
            "guide",
            "指南",
            "case",
            "案例",
            "poster",
            "宣传海报",
            "main_image",
            "商品主图",
            "training",
            "培训资料",
            "manual",
            "使用说明书");
    /** 仅包含纯函数。 */
    private MetadataAdvice() {}
    /** 原始位置与候选句。
     * @param start 规范化正文内从 1 开始的字符位置
     * @param text 可直接核对的原文
     */
    public record Sentence(int start, String text) {}
    /** 供模型选择的受控输入，无身份、存储引用或权限数据。
     * @param sentences 从 1 开始的句号编号对应原文
     * @param types 当前允许选择的类型编码及名称
     * @param truncated 是否还有未进入候选的正文
     */
    public record Input(List<Sentence> sentences, Map<String, String> types, boolean truncated) {}
    /** 服务端验证前的候选，数字和枚举都不参与授权。
     * @param sentence 摘要候选句序号，从 1 开始
     * @param tags 来自原文的关键词
     * @param typeCode 允许的资料类型，无合适项时为空串
     * @param confidence 模型自评分，0 至 100，本地规则为空
     */
    public record Choice(int sentence, List<String> tags, String typeCode, Integer confidence) {}
    /** 仅记录原文位置，不能凭运行标识重新读取文件。
     * @param field 建议类别 SUMMARY、TAG 或 TYPE
     * @param start 规范化正文起始位置，从 1 开始
     * @param length 位置长度，单位为 Unicode 码点
     * @param confidence 模型自评分，非正确率，规则模式不提供
     */
    public record Evidence(String field, int start, int length, Integer confidence) {}
    /** 已核对的建议。
     * @param summary 原句摘要
     * @param tags 原文中实际出现的去重关键词
     * @param typeCode 当前允许的类型编码，空串表示未建议
     * @param evidence 每项对应位置
     */
    public record Result(String summary, List<String> tags, String typeCode, List<Evidence> evidence) {}

    /** 生成有限候选，对同名停用类型不回退到内置定义。 */
    public static Input prepare(String body, List<ContentTypeRule> rules) {
        var types = new TreeMap<>(TYPES);
        for (var rule : rules) {
            if (rule.enabled()) types.put(rule.code(), rule.name());
            else types.remove(rule.code());
        }
        var sentences = new ArrayList<Sentence>();
        var matcher = SENTENCE.matcher(body);
        boolean truncated = false;
        while (matcher.find()) {
            if (sentences.size() == MAX_SENTENCES) {
                truncated = true;
                break;
            }
            String value = matcher.group();
            String text = value.strip();
            if (text.isEmpty() || text.codePoints().noneMatch(Character::isLetterOrDigit)) continue;
            int start = matcher.start() + value.indexOf(text);
            sentences.add(new Sentence(body.codePointCount(0, start) + 1, text));
        }
        if (sentences.isEmpty()) throw new AssetStateException("原件没有可用文字，请手工填写");
        if (types.size() > 100) throw new AssetStateException("当前可用类型超过 100 项，请手工选择");
        return new Input(List.copyOf(sentences), Collections.unmodifiableMap(types), truncated);
    }

    /** 标签候选限定为正文中真实出现的短语、型号及重复汉字词组，避免模型生成无法定位的近义词。 */
    public static List<String> keywords(Input input) {
        var counts = new LinkedHashMap<String, Integer>();
        var repeated = new LinkedHashMap<String, Integer>();
        for (var sentence : input.sentences()) {
            var matcher = TERM.matcher(sentence.text());
            while (matcher.find()) {
                String term = matcher.group();
                counts.merge(term, 1, Integer::sum);
                if (Character.UnicodeScript.of(term.codePointAt(0)) != Character.UnicodeScript.HAN) continue;
                int[] chars = term.codePoints().toArray();
                // 只补充在原文中出现至少两次的短词，不将每个切片都作为候选。
                for (int len = 2; len <= 4 && len < chars.length; len++) {
                    for (int offset = 0; offset + len <= chars.length; offset++)
                        repeated.merge(new String(chars, offset, len), 1, Integer::sum);
                }
            }
        }
        // 同一完整词组反复出现时，不再把其内部的所有双字切片都推荐给用户。
        var distinct = new LinkedHashMap<>(counts);
        repeated.forEach((word, count) -> {
            if (count >= 2
                    && counts.entrySet().stream()
                            .noneMatch(entry ->
                                    entry.getValue() >= count && entry.getKey().contains(word)))
                distinct.merge(word, count, Integer::sum);
        });
        // 包含数字的型号和编号优先于普通高频词，保留原始大小写和前导零。
        return distinct.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Integer>, Boolean>comparing(
                                entry -> entry.getKey().codePoints().anyMatch(Character::isDigit))
                        .reversed()
                        .thenComparing(
                                Map.Entry.<String, Integer>comparingByValue().reversed()))
                .limit(48)
                .map(Map.Entry::getKey)
                .toList();
    }

    /** 本地规则优先前五句中信息较多的长句，按出现次数和首次出现顺序推荐原文中的关键词。 */
    public static Choice rules(Input input) {
        var tags = keywords(input).stream().limit(5).toList();
        String type = input.types().entrySet().stream()
                .filter(t -> input.sentences().getFirst().text().contains(t.getValue()))
                .max(Comparator.comparingInt(t -> t.getValue().length()))
                .map(Map.Entry::getKey)
                .orElse("");
        var lead = input.sentences().stream()
                .limit(5)
                .max(Comparator.comparingInt(row -> row.text().length()))
                .orElseThrow();
        return new Choice(input.sentences().indexOf(lead) + 1, tags, type, null);
    }

    /** 数字越界、伪造类型或置信度时整次拒绝。标签仅保留可在候选原句中定位的短语。 */
    public static Result verify(Input input, Choice choice, boolean model) {
        if (choice == null
                || choice.sentence() < 1
                || choice.sentence() > input.sentences().size()
                || choice.tags() == null
                || choice.tags().size() > 8
                || choice.typeCode() == null
                || (!choice.typeCode().isEmpty() && !input.types().containsKey(choice.typeCode()))
                || model != (choice.confidence() != null)
                || (model && (choice.confidence() < 0 || choice.confidence() > 100)))
            throw new IllegalArgumentException("整理建议不符合输出约束");
        var selected = input.sentences().get(choice.sentence() - 1);
        int size = selected.text().codePointCount(0, selected.text().length());
        var evidence = new ArrayList<Evidence>();
        evidence.add(new Evidence("SUMMARY", selected.start(), size, choice.confidence()));
        if (!choice.typeCode().isEmpty()) {
            var basis = input.sentences().stream()
                    .filter(line -> line.text().contains(input.types().get(choice.typeCode())))
                    .findFirst()
                    .orElse(selected);
            evidence.add(new Evidence(
                    "TYPE",
                    basis.start(),
                    basis.text().codePointCount(0, basis.text().length()),
                    choice.confidence()));
        }
        var tags = new LinkedHashSet<String>();
        for (String tag : choice.tags()) {
            if (tag == null
                    || tag.isBlank()
                    || tag.length() > 32
                    || !tag.equals(tag.strip())
                    || tag.contains(",")
                    || tag.contains("，")
                    || tag.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("整理标签无效");
            for (var sentence : input.sentences()) {
                int pos = sentence.text().indexOf(tag);
                if (pos < 0) continue;
                if (tags.add(tag))
                    evidence.add(new Evidence(
                            "TAG",
                            sentence.start() + sentence.text().codePointCount(0, pos),
                            tag.codePointCount(0, tag.length()),
                            choice.confidence()));
                break;
            }
        }
        return new Result(selected.text(), List.copyOf(tags), choice.typeCode(), List.copyOf(evidence));
    }
}
