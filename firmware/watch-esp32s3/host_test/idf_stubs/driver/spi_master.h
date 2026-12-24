#ifndef DRIVER_SPI_MASTER_H
#define DRIVER_SPI_MASTER_H
#include <stddef.h>
#include <stdint.h>
#include "esp_err.h"
#define SPI2_HOST 1
#define SPI_DMA_CH_AUTO 3
#define SPICOMMON_BUSFLAG_QUAD (1u << 2)
#define SPI_DEVICE_HALFDUPLEX (1u << 4)
#define SPI_DEVICE_NO_DUMMY (1u << 6)
#define SPI_TRANS_MODE_QIO (1u << 1)
#define SPI_TRANS_CS_KEEP_ACTIVE (1u << 4)
#define SPI_TRANS_VARIABLE_CMD (1u << 5)
#define SPI_TRANS_VARIABLE_ADDR (1u << 6)
typedef struct spi_device_t *spi_device_handle_t;
typedef struct {
    int sclk_io_num;
    int data0_io_num;
    int data1_io_num;
    int data2_io_num;
    int data3_io_num;
    int max_transfer_sz;
    uint32_t flags;
} spi_bus_config_t;
typedef struct {
    int clock_speed_hz;
    uint8_t mode;
    int spics_io_num;
    int queue_size;
    uint32_t flags;
} spi_device_interface_config_t;
typedef struct {
    uint32_t flags;
    uint16_t cmd;
    uint64_t addr;
    size_t length;
    const void *tx_buffer;
} spi_transaction_t;
typedef struct {
    spi_transaction_t base;
    uint8_t command_bits;
    uint8_t address_bits;
} spi_transaction_ext_t;
esp_err_t spi_bus_initialize(int host, const spi_bus_config_t *cfg, int dma_chan);
esp_err_t spi_bus_add_device(int host, const spi_device_interface_config_t *cfg, spi_device_handle_t *out);
esp_err_t spi_device_acquire_bus(spi_device_handle_t handle, uint32_t wait);
void spi_device_release_bus(spi_device_handle_t handle);
esp_err_t spi_device_polling_transmit(spi_device_handle_t handle, spi_transaction_t *t);
#endif
