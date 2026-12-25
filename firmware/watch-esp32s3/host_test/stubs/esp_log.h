#pragma once
void host_log_stub(const char *fmt, ...);
#define ESP_LOGE(...) host_log_stub(__VA_ARGS__)
#define ESP_LOGW(...) host_log_stub(__VA_ARGS__)
#define ESP_LOGI(...) host_log_stub(__VA_ARGS__)
#define ESP_LOGD(...) host_log_stub(__VA_ARGS__)
