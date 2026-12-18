package com.aicompanion;

import net.minecraftforge.common.ForgeConfigSpec;

/** Настройки мода: файл config/aicompanion-common.toml появится после первого запуска. */
public class Config {
    private static final ForgeConfigSpec.Builder B = new ForgeConfigSpec.Builder();

    public static final ForgeConfigSpec.ConfigValue<String> API_KEY = B
            .comment("Ваш API-ключ Anthropic (https://console.anthropic.com). Никому не показывайте этот файл.")
            .define("apiKey", "");

    public static final ForgeConfigSpec.ConfigValue<String> API_URL = B
            .comment("Адрес API (формат Anthropic Messages API).")
            .define("apiUrl", "https://api.anthropic.com/v1/messages");

    public static final ForgeConfigSpec.ConfigValue<String> MODEL = B
            .comment("Модель. claude-haiku-5-5 быстрее и дешевле, claude-sonnet-5-5 умнее.")
            .define("model", "claude-haiku-5-5");

    public static final ForgeConfigSpec.ConfigValue<String> NAME = B
            .comment("Имя компаньона. Чтобы с ним поговорить, начните сообщение в чате с этого имени.")
            .define("companionName", "Нейро");

    public static final ForgeConfigSpec.IntValue MAX_HISTORY = B
            .comment("Сколько последних сообщений диалога помнит компаньон (больше значит дороже запросы).")
            .defineInRange("maxHistoryMessages", 12, 2, 60);

    public static final ForgeConfigSpec SPEC = B.build();
}
