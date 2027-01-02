/*
 * ESP-IDF shared I2C HAL (SDA=15, SCL=14) for PCF85063, AXP2101, and QMI8658
 * on Waveshare ESP32-S3-Touch-AMOLED-2.06.
 *
 * Clean-room port adapted from reynsys/Sylkron hw.c (Apache-2.0).
 * Upstream: https://github.com/reynsys/Sylkron
 * Commit: 8ba505ca37228a2c87b1a8ced4711d8cfd62b4a7
 * SPDX-License-Identifier: Apache-2.0
 */
#include "watch_board_pins.h"
#include "watch_power.h"

#include <string.h>

#include "driver/gpio.h"
#include "driver/i2c_master.h"
#include "esp_check.h"
#include "esp_log.h"

static const char *TAG = "watch_hw";

static i2c_master_dev_handle_t s_rtc_dev;
static i2c_master_dev_handle_t s_pmu_dev;
static i2c_master_dev_handle_t s_imu_dev;
static bool s_hw_ready;

static esp_err_t hw_reg_read(i2c_master_dev_handle_t dev, uint8_t reg, uint8_t *buf, size_t len)
{
    if (dev == NULL || buf == NULL || len == 0) return ESP_ERR_INVALID_ARG;
    return i2c_master_transmit_receive(dev, &reg, 1, buf, len, 100);
}

static esp_err_t hw_reg_write(i2c_master_dev_handle_t dev, uint8_t reg, const uint8_t *buf, size_t len)
{
    if (dev == NULL || buf == NULL || len > 15) return ESP_ERR_INVALID_ARG;
    uint8_t tmp[16];
    tmp[0] = reg;
    memcpy(&tmp[1], buf, len);
    return i2c_master_transmit(dev, tmp, len + 1, 100);
}

static esp_err_t hw_reg_bits(i2c_master_dev_handle_t dev, uint8_t reg, uint8_t mask, uint8_t val)
{
    uint8_t cur = 0;
    ESP_RETURN_ON_ERROR(hw_reg_read(dev, reg, &cur, 1), TAG, "read failed");
    uint8_t next = (uint8_t)((cur & ~mask) | (val & mask));
    return (next == cur) ? ESP_OK : hw_reg_write(dev, reg, &next, 1);
}

esp_err_t watch_hw_init_i2c_devices(i2c_master_bus_handle_t bus)
{
    if (bus == NULL) return ESP_ERR_INVALID_ARG;
    const i2c_device_config_t rtc_cfg = {
        .dev_addr_length = I2C_ADDR_BIT_LEN_7,
        .device_address = WATCH_I2C_ADDR_PCF85063,
        .scl_speed_hz = 400000,
    };
    const i2c_device_config_t pmu_cfg = {
        .dev_addr_length = I2C_ADDR_BIT_LEN_7,
        .device_address = WATCH_I2C_ADDR_AXP2101,
        .scl_speed_hz = 400000,
    };
    const i2c_device_config_t imu_cfg = {
        .dev_addr_length = I2C_ADDR_BIT_LEN_7,
        .device_address = WATCH_I2C_ADDR_QMI8658,
        .scl_speed_hz = 400000,
    };

    ESP_RETURN_ON_ERROR(i2c_master_bus_add_device(bus, &rtc_cfg, &s_rtc_dev), TAG, "rtc add failed");
    ESP_RETURN_ON_ERROR(i2c_master_bus_add_device(bus, &pmu_cfg, &s_pmu_dev), TAG, "pmu add failed");
    ESP_RETURN_ON_ERROR(i2c_master_bus_add_device(bus, &imu_cfg, &s_imu_dev), TAG, "imu add failed");

    /* AXP2101 charger config for Waveshare 2.06 (no TS thermistor wired) */
    (void)hw_reg_bits(s_pmu_dev, 0x30u, (uint8_t)(1u << 1), 0x00u);
    (void)hw_reg_bits(s_pmu_dev, 0x61u, 0x0Fu, 2u);   /* precharge 50 mA */
    (void)hw_reg_bits(s_pmu_dev, 0x62u, 0x1Fu, 10u);  /* charge 400 mA */
    (void)hw_reg_bits(s_pmu_dev, 0x63u, 0x0Fu, 1u);   /* termination 25 mA */
    (void)hw_reg_bits(s_pmu_dev, 0x64u, 0x07u, 3u);   /* 4.2 V target */
    (void)hw_reg_bits(s_pmu_dev, 0x18u, (uint8_t)(1u << 1), (uint8_t)(1u << 1));

    s_hw_ready = true;
    return ESP_OK;
}

esp_err_t watch_hw_read_battery(watch_batt_t *out)
{
    if (!s_hw_ready || out == NULL) return ESP_ERR_INVALID_STATE;
    uint8_t s1 = 0, s2 = 0, pct = 0, vbat[2] = {0, 0};
    ESP_RETURN_ON_ERROR(hw_reg_read(s_pmu_dev, 0x00u, &s1, 1), TAG, "pmu s1");
    ESP_RETURN_ON_ERROR(hw_reg_read(s_pmu_dev, 0x01u, &s2, 1), TAG, "pmu s2");
    ESP_RETURN_ON_ERROR(hw_reg_read(s_pmu_dev, 0xA4u, &pct, 1), TAG, "pmu pct");
    ESP_RETURN_ON_ERROR(hw_reg_read(s_pmu_dev, 0x34u, vbat, 2), TAG, "pmu vbat");
    watch_axp2101_decode(s1, s2, pct, vbat, out);
    return ESP_OK;
}

esp_err_t watch_hw_read_rtc(watch_rtc_time_t *out)
{
    if (!s_hw_ready || out == NULL) return ESP_ERR_INVALID_STATE;
    uint8_t regs[7];
    ESP_RETURN_ON_ERROR(hw_reg_read(s_rtc_dev, 0x04u, regs, sizeof(regs)), TAG, "rtc read");
    watch_pcf85063_decode(regs, out);
    return ESP_OK;
}

esp_err_t watch_hw_write_rtc(const watch_rtc_time_t *in)
{
    if (!s_hw_ready || in == NULL) return ESP_ERR_INVALID_STATE;
    uint8_t regs[7];
    watch_pcf85063_encode(in, regs);
    return hw_reg_write(s_rtc_dev, 0x04u, regs, sizeof(regs));
}

esp_err_t watch_hw_read_imu_accel_g(float out_g[3])
{
    if (!s_hw_ready || out_g == NULL) return ESP_ERR_INVALID_STATE;
    uint8_t raw[6];
    ESP_RETURN_ON_ERROR(hw_reg_read(s_imu_dev, 0x35u, raw, sizeof(raw)), TAG, "imu read");
    /* +/- 8g full scale (4096 LSB/g) */
    for (int i = 0; i < 3; i++) {
        int16_t v = (int16_t)((uint16_t)raw[i * 2] | ((uint16_t)raw[i * 2 + 1] << 8));
        out_g[i] = (float)v / 4096.0f;
    }
    return ESP_OK;
}
