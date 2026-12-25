#pragma once
#include "freertos/FreeRTOS.h"
typedef void (*TaskFunction_t)(void *);
BaseType_t xTaskCreate(TaskFunction_t f, const char *name, unsigned stack, void *arg, unsigned prio, void *handle);
void vTaskDelay(TickType_t t);
void vTaskDelete(void *t);
