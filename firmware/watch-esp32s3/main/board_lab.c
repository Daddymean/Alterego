// SPDX-License-Identifier: Apache-2.0
// CO5300 init sequence and pin configuration adapted from the Apache-2.0
// Waveshare board pack v0.3.9, commit ea1460dd27fbe620810666b599d283141ce2b08b.
#include "lab_model.h"
#include "board_lab_model.h"
#include "driver/gpio.h"
#include "driver/spi_master.h"
#include "driver/i2c_master.h"
#include "esp_lcd_panel_io.h"
#include "esp_lcd_panel_ops.h"
#include "esp_lcd_sh8601.h"
#include "esp_lcd_touch_cst816s.h"
#include "esp_lcd_touch_ft5x06.h"
#include "esp_heap_caps.h"
#include "esp_log.h"
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/semphr.h"

#define ROWS 20
static const char *TAG="ghost_link_lab";
static esp_lcd_panel_handle_t panel;
static esp_lcd_panel_io_handle_t lcd_io, touch_io;
static esp_lcd_touch_handle_t touch;
static SemaphoreHandle_t transfer_done, touch_irq;
static bool cst;
static uint16_t *tile;
static const sh8601_lcd_init_cmd_t init_cmds[] = {
    {0x11,NULL,0,120}, {0xC4,(const uint8_t[]){0x80},1,0},
    {0x44,(const uint8_t[]){0x01,0xD1},2,0}, {0x35,(const uint8_t[]){0x00},1,0},
    {0x53,(const uint8_t[]){0x20},1,10}, {0x63,(const uint8_t[]){0xFF},1,10},
    {0x51,(const uint8_t[]){0x00},1,10},
    {0x2A,(const uint8_t[]){0x00,0x16,0x01,0xAF},4,0},
    {0x2B,(const uint8_t[]){0x00,0x00,0x01,0xF5},4,0},
    {0x29,NULL,0,10}
};
static bool on_color(esp_lcd_panel_io_handle_t io, esp_lcd_panel_io_event_data_t *evt, void *ctx) {
    (void)io;(void)evt;(void)ctx;
    BaseType_t wake=pdFALSE; xSemaphoreGiveFromISR(transfer_done,&wake); return wake==pdTRUE;
}
static void on_touch(esp_lcd_touch_handle_t tp) {
    (void)tp;BaseType_t wake=pdFALSE;xSemaphoreGiveFromISR(touch_irq,&wake);
    if(wake==pdTRUE) portYIELD_FROM_ISR();
}
static esp_err_t draw(uint32_t count) {
    for(unsigned y=0;y<LAB_HEIGHT;y+=ROWS){
        unsigned n=LAB_HEIGHT-y<ROWS?LAB_HEIGHT-y:ROWS;
        if(!lab_render_rows(tile,LAB_WIDTH*ROWS,y,n,count)) return ESP_ERR_INVALID_ARG;
        esp_err_t err=esp_lcd_panel_draw_bitmap(panel,0,(int)y,LAB_WIDTH,(int)(y+n),tile);
        if(err!=ESP_OK) return err;
        // The DMA tile may be rewritten only after this transfer completes.
        if(xSemaphoreTake(transfer_done,pdMS_TO_TICKS(1000))!=pdTRUE) return ESP_ERR_TIMEOUT;
    }
    return ESP_OK;
}
static esp_err_t init_display(void) {
    transfer_done=xSemaphoreCreateBinary();
    tile=heap_caps_malloc(LAB_WIDTH*ROWS*sizeof(*tile),MALLOC_CAP_DMA|MALLOC_CAP_INTERNAL);
    if(!transfer_done||!tile) return ESP_ERR_NO_MEM;
    const spi_bus_config_t bus=SH8601_PANEL_BUS_QSPI_CONFIG(11,4,5,6,7,LAB_WIDTH*ROWS*2);
    esp_err_t err=spi_bus_initialize(SPI2_HOST,&bus,SPI_DMA_CH_AUTO);
    if(err!=ESP_OK) return err;
    const esp_lcd_panel_io_spi_config_t io=SH8601_PANEL_IO_QSPI_CONFIG(12,on_color,NULL);
    if((err=esp_lcd_new_panel_io_spi((esp_lcd_spi_bus_handle_t)SPI2_HOST,&io,&lcd_io))!=ESP_OK) return err;
    const sh8601_vendor_config_t vendor={.init_cmds=init_cmds,
        .init_cmds_size=sizeof(init_cmds)/sizeof(init_cmds[0]),.flags.use_qspi_interface=1};
    const esp_lcd_panel_dev_config_t cfg={.reset_gpio_num=8,.rgb_ele_order=LCD_RGB_ELEMENT_ORDER_RGB,
        .data_endian=LCD_RGB_DATA_ENDIAN_BIG,.bits_per_pixel=16,.vendor_config=(void *)&vendor};
    if((err=esp_lcd_new_panel_sh8601(lcd_io,&cfg,&panel))!=ESP_OK) return err;
    if((err=esp_lcd_panel_reset(panel))!=ESP_OK) return err;
    if((err=esp_lcd_panel_init(panel))!=ESP_OK) return err;
    if((err=esp_lcd_panel_set_gap(panel,22,0))!=ESP_OK) return err;
    return esp_lcd_panel_disp_on_off(panel,true);
}
static esp_err_t init_touch(void) {
    touch_irq=xSemaphoreCreateBinary();
    if(!touch_irq) return ESP_ERR_NO_MEM;
    const i2c_master_bus_config_t bus_cfg={.i2c_port=I2C_NUM_1,.sda_io_num=15,.scl_io_num=14,
        .clk_source=I2C_CLK_SRC_DEFAULT,.glitch_ignore_cnt=0,.flags.enable_internal_pullup=false};
    i2c_master_bus_handle_t bus;
    esp_err_t err=i2c_new_master_bus(&bus_cfg,&bus);
    if(err!=ESP_OK)return err;
    if((err=gpio_set_direction(9,GPIO_MODE_OUTPUT))!=ESP_OK)return err;
    if((err=gpio_set_level(9,0))!=ESP_OK)return err;
    vTaskDelay(pdMS_TO_TICKS(20));
    if((err=gpio_set_level(9,1))!=ESP_OK)return err;
    vTaskDelay(pdMS_TO_TICKS(120));
    esp_err_t a=i2c_master_probe(bus,0x15,100), b=i2c_master_probe(bus,0x38,100);
    if((a!=ESP_OK&&a!=ESP_ERR_NOT_FOUND)||(b!=ESP_OK&&b!=ESP_ERR_NOT_FOUND)) return ESP_FAIL;
    if((a==ESP_OK)==(b==ESP_OK)) return ESP_ERR_NOT_FOUND;
    cst=a==ESP_OK;
    const esp_lcd_panel_io_i2c_config_t io={.dev_addr=cst?0x15:0x38,.lcd_cmd_bits=8,
        .scl_speed_hz=400000,.flags.disable_control_phase=true};
    if((err=esp_lcd_new_panel_io_i2c(bus,&io,&touch_io))!=ESP_OK)return err;
    const esp_lcd_touch_config_t cfg={.x_max=LAB_WIDTH,.y_max=LAB_HEIGHT,.rst_gpio_num=GPIO_NUM_NC,
        .int_gpio_num=38,.levels={.reset=0,.interrupt=0},
        .interrupt_callback=on_touch};
    return cst?esp_lcd_touch_new_i2c_cst816s(touch_io,&cfg,&touch):
               esp_lcd_touch_new_i2c_ft5x06(touch_io,&cfg,&touch);
}
/* Single DMA strip; callback runs with downlink lock held. A timeout is
 * terminal: never reuse a DMA buffer that might still be in flight. */
static bool paint_status(companion_lab_view_t view, void *ctx)
{
    int *previous=ctx;
    if (*previous == (int)view) return true;
    if (!board_lab_render_status(view,tile,LAB_WIDTH*ROWS)) return false;
    if (esp_lcd_panel_draw_bitmap(panel,0,190,LAB_WIDTH,210,tile)!=ESP_OK) return false;
    if (xSemaphoreTake(transfer_done,pdMS_TO_TICKS(100))!=pdTRUE) return false;
    *previous=(int)view;
    return true;
}
static void board_task(void *arg)
{
    (void)arg;
    esp_err_t err=init_display();
    if(err!=ESP_OK){ESP_LOGE(TAG,"display init failed");goto done;}
    err=init_touch();
    if(err!=ESP_OK){ESP_LOGE(TAG,"touch init failed");goto done;}
    if(draw(0)!=ESP_OK){ESP_LOGE(TAG,"initial draw failed");goto done;}
    int previous=-1;
    if(!companion_downlink_lab_render(paint_status,&previous)) goto done;
    uint8_t brightness=64;
    if(esp_lcd_panel_io_tx_param(lcd_io,0x02005100,&brightness,1)!=ESP_OK) goto done;
    lab_model_t model={0};
    unsigned active_polls=0;
    for(;;){
        /* FT variants may sleep while idle: use IRQ to wake, then poll
         * only during contact, bounded to 2s. CST remains IRQ-driven. */
        bool poll=!cst&&active_polls>0;
        bool irq=xSemaphoreTake(touch_irq,pdMS_TO_TICKS(poll?40:100))==pdTRUE;
        if(irq||poll){
            uint8_t raw[5];
            bool pressed; uint16_t x,y;
            err=esp_lcd_panel_io_rx_param(touch_io,0x02,raw,sizeof(raw));
            if(err==ESP_OK&&board_lab_decode_touch(raw,&pressed,&x,&y)){
                if(!cst) {
                    if(!pressed) active_polls=0;
                    else if(irq) active_polls=50;
                    else if(active_polls) active_polls--;
                }
                if(lab_touch(&model,true,pressed,x,y)) (void)companion_downlink_lab_tap();
            } else {
                /* A transport error, malformed count or multi-contact cannot
                 * stand in for release and cannot arm a new TAP. */
                model.armed=false;
                if(active_polls) active_polls--;
            }
        }
        if(!companion_downlink_lab_render(paint_status,&previous)) {
            ESP_LOGE(TAG,"HUD transfer stopped");
            /* Best effort darken; not a physical success claim. */
            uint8_t off=0;
            (void)esp_lcd_panel_io_tx_param(lcd_io,0x02005100,&off,1);
            break;
        }
    }
done:
    vTaskDelete(NULL);
}
int companion_board_lab_start(void)
{
    return xTaskCreate(board_task,"ghost_board_lab",4096,NULL,3,NULL)==pdPASS?0:-1;
}
