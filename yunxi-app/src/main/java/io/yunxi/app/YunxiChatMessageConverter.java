package io.yunxi.app;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.chat.completions.converter.ChatMessageConverter;
import io.agentscope.core.chat.completions.model.ChatMessage;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.URLSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 通用多模态消息转换器：在 OpenAI 兼容 chat/completions 入口支持 content 数组中的 text 与 image_url。
 *
 * <p>底层 AgentScope 框架默认只把 content 当纯文本；本转换器以产品平面增强形式覆写，不改框架源码，
 * 对纯文本消息保持原转换语义，对图片消息按 data URL 或 HTTP URL 构造 ImageBlock。</p>
 */
@Component
@Primary
public class YunxiChatMessageConverter extends ChatMessageConverter {

    /** JSON 对象映射器。 */
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public List<Msg> convertMessages(List<ChatMessage> chatMessages) {
        if (chatMessages == null || chatMessages.isEmpty()) {
            return List.of();
        }
        List<Msg> result = new ArrayList<>();
        for (ChatMessage chatMsg : chatMessages) {
            if (chatMsg == null) {
                continue;
            }
            List<ContentBlock> multimodal = tryParseMultimodal(chatMsg.getContent());
            if (multimodal == null) {
                result.addAll(super.convertMessages(List.of(chatMsg)));
                continue;
            }
            ChatMessage textOnly = new ChatMessage(chatMsg.getRole(), "");
            Msg base = super.convertMessages(List.of(textOnly)).get(0);
            result.add(Msg.builder().role(base.getRole())
                    .content(multimodal.toArray(new ContentBlock[0])).build());
        }
        return result;
    }

    /** 解析 OpenAI 多模态 content 数组；非数组或不含有效块返回 null（回退纯文本）。 */
    private static List<ContentBlock> tryParseMultimodal(String content) {
        if (content == null || !content.stripLeading().startsWith("[")) {
            return null;
        }
        try {
            List<Map<String, Object>> items = JSON.readValue(content,
                    new TypeReference<List<Map<String, Object>>>() {});
            List<ContentBlock> blocks = new ArrayList<>();
            for (Map<String, Object> item : items) {
                if (item == null) {
                    continue;
                }
                String type = String.valueOf(item.get("type"));
                if ("text".equals(type) && item.get("text") != null) {
                    blocks.add(TextBlock.builder().text(String.valueOf(item.get("text"))).build());
                } else if ("image_url".equals(type)) {
                    Object imageUrl = item.get("image_url");
                    String url = imageUrl instanceof Map<?, ?> map && map.get("url") != null
                            ? String.valueOf(map.get("url")) : String.valueOf(imageUrl);
                    if (url != null && !url.isBlank() && !"null".equals(url)) {
                        blocks.add(imageBlock(url));
                    }
                }
            }
            return blocks.isEmpty() ? null : blocks;
        } catch (Exception exception) {
            return null;
        }
    }

    /** 按 data URL 或普通 URL 构造 ImageBlock。 */
    private static ImageBlock imageBlock(String url) {
        if (url.startsWith("data:image/")) {
            int comma = url.indexOf(',');
            int marker = url.indexOf(";base64,");
            if (comma > 0 && marker > 0 && marker < comma) {
                String mediaType = url.substring("data:".length(), marker);
                String data = url.substring(comma + 1);
                return ImageBlock.builder()
                        .source(Base64Source.builder().mediaType(mediaType).data(data).build())
                        .build();
            }
        }
        return ImageBlock.builder().source(URLSource.builder().url(url).build()).build();
    }
}
