package io.yunxi.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.chat.completions.model.ChatMessage;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.URLSource;
import java.util.List;
import org.junit.jupiter.api.Test;

/** OpenAI 兼容入口通用多模态消息转换测试。 */
class YunxiChatMessageConverterTest {

    /** 纯文本消息保持框架原语义。 */
    @Test
    void keepsPlainTextMessage() {
        YunxiChatMessageConverter converter = new YunxiChatMessageConverter();
        List<Msg> msgs = converter.convertMessages(List.of(new ChatMessage("user", "你好")));
        assertThat(msgs).hasSize(1);
        assertThat(msgs.get(0).getContentBlocks(TextBlock.class).get(0).getText()).isEqualTo("你好");
    }

    /** content 数组中的 text 与 data URL 图片转换为 TextBlock + ImageBlock。 */
    @Test
    void convertsTextAndBase64Image() {
        String content = "[{\"type\":\"text\",\"text\":\"这是红烧肉吗\"},"
                + "{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/png;base64,QUJD\"}}]";
        YunxiChatMessageConverter converter = new YunxiChatMessageConverter();
        List<Msg> msgs = converter.convertMessages(List.of(new ChatMessage("user", content)));
        assertThat(msgs).hasSize(1);
        assertThat(msgs.get(0).getContentBlocks(TextBlock.class).get(0).getText()).isEqualTo("这是红烧肉吗");
        List<ImageBlock> images = msgs.get(0).getContentBlocks(ImageBlock.class);
        assertThat(images).hasSize(1);
        assertThat(((Base64Source) images.get(0).getSource()).getData()).isEqualTo("QUJD");
    }

    /** HTTP 图片 URL 构造 URLSource，供远程多模态模型拉取。 */
    @Test
    void convertsHttpImageUrl() {
        String content = "[{\"type\":\"image_url\",\"image_url\":{\"url\":\"https://example.com/dish.jpg\"}}]";
        YunxiChatMessageConverter converter = new YunxiChatMessageConverter();
        List<Msg> msgs = converter.convertMessages(List.of(new ChatMessage("user", content)));
        assertThat(msgs.get(0).getContentBlocks(ImageBlock.class)).hasSize(1);
        assertThat(((URLSource) msgs.get(0).getContentBlocks(ImageBlock.class).get(0).getSource()).getUrl())
                .isEqualTo("https://example.com/dish.jpg");
    }

    /** 畸形数组回退为纯文本，不抛异常。 */
    @Test
    void fallsBackOnMalformedArray() {
        YunxiChatMessageConverter converter = new YunxiChatMessageConverter();
        List<Msg> msgs = converter.convertMessages(List.of(new ChatMessage("user", "[not json")));
        assertThat(msgs).hasSize(1);
        assertThat(msgs.get(0).getContentBlocks(TextBlock.class).get(0).getText()).isEqualTo("[not json");
    }
}
