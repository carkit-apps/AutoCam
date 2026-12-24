package com.kooo.evcam.remote.core;

/**
 * 聊天标识接口
 * 统一封装不同平台的聊天 ID
 */
public interface ChatIdentifier {
    
    /**
     * 获取字符串形式的 ID（用于日志和存储）
     */
    String getId();
    
    /**
     * 获取所属平台
     */
    RemotePlatform getPlatform();
    
    // ==================== 静态工厂方法 ====================
    
    /**
     * 创建 Telegram 聊天标识
     */
    static TelegramChatId telegram(long chatId) {
        return new TelegramChatId(chatId);
    }
    
    // ==================== 具体实现类 ====================

    /**
     * Telegram 聊天标识
     */
    class TelegramChatId implements ChatIdentifier {
        private final long chatId;
        
        public TelegramChatId(long chatId) {
            this.chatId = chatId;
        }
        
        @Override
        public String getId() {
            return String.valueOf(chatId);
        }
        
        @Override
        public RemotePlatform getPlatform() {
            return RemotePlatform.TELEGRAM;
        }
        
        public long getChatId() {
            return chatId;
        }
        
        @Override
        public String toString() {
            return "Telegram[" + chatId + "]";
        }
    }
    
}
