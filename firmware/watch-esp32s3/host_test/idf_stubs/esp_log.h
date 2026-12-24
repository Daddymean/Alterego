#ifndef ESP_LOG_H
#define ESP_LOG_H
static inline void idf_stub_log(const char *tag, const char *fmt, ...)
{
    (void)tag;
    (void)fmt;
}
#define ESP_LOGI(tag, fmt, ...) idf_stub_log((tag), (fmt), ##__VA_ARGS__)
#define ESP_LOGW(tag, fmt, ...) idf_stub_log((tag), (fmt), ##__VA_ARGS__)
#define ESP_LOGE(tag, fmt, ...) idf_stub_log((tag), (fmt), ##__VA_ARGS__)
#endif
