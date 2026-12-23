/*
 * MediaTek MT6261 / MT6260 / MT6250 / MT6225 (MAUI OS / Nucleus PLUS)
 * Machine and Core Peripheral Emulation for QEMU (arm-softmmu)
 *
 * Copyright (c) 2026 MAUI Emulator Contributors
 * SPDX-License-Identifier: GPL-2.0-or-later
 *
 * Implements the ARM7EJ-S / ARM926EJ-S memory map, EMI remap controller,
 * CONFIG chip-ID block, RGU watchdog stub, PLL/PMU/RTC ready stubs,
 * CIRQ interrupt controller, GPT/OSTimer Nucleus tick source, UART1,
 * Keypad matrix scanner, RGB565 LCM framebuffer, and a runtime MMIO
 * override/trap logger driven by the Android MAUI Emulator frontend.
 */

#include "qemu/osdep.h"
#include "qapi/error.h"
#include "qapi/visitor.h"
#include "cpu.h"
#include "hw/arm/boot.h"
#include "hw/boards.h"
#include "hw/char/serial-mm.h"
#include "hw/irq.h"
#include "hw/loader.h"
#include "hw/sysbus.h"
#include "qemu/error-report.h"
#include "qemu/timer.h"
#include "sysemu/block-backend.h"
#include "sysemu/sysemu.h"
#include "ui/console.h"
#include "ui/input.h"
#include "ui/pixel_ops.h"

#define MTK_IRAM_BASE       0x70000000ULL
#define MTK_IRAM_SIZE       (64 * 1024)
#define MTK_CONFIG_BASE     0x80000000ULL
#define MTK_RGU_BASE        0xA0030000ULL
#define MTK_EMI_BASE        0xA0050000ULL
#define MTK_CIRQ_BASE       0xA0060000ULL
#define MTK_KP_BASE         0xA0070000ULL
#define MTK_UART1_BASE      0xA0080000ULL
#define MTK_GPT_BASE        0xA00C0000ULL
#define MTK_PLL_BASE        0xA0170000ULL
#define MTK_LCM_BASE        0xA0450000ULL
#define MTK_PMU_BASE        0xA0700000ULL
#define MTK_RTC_BASE        0xA0710000ULL
#define MTK_MMIO_CATCH_BASE 0x80000000ULL
#define MTK_MMIO_CATCH_SIZE 0x21000000ULL

#define MTK_MAX_OVERRIDES   128
#define MTK_KP_IRQ          14
#define MTK_GPT_IRQ         10

typedef struct MtkMmioOverride {
    uint32_t addr;
    uint32_t value;
} MtkMmioOverride;

typedef struct Mtk626xMachineState {
    MachineState parent_obj;

    ARMCPU *cpu;
    MemoryRegion flash_mem;
    MemoryRegion ram_mem;
    MemoryRegion iram_mem;
    MemoryRegion boot_alias_flash;
    MemoryRegion boot_alias_ram;

    MemoryRegion mmio_catchall;
    MemoryRegion mmio_config;
    MemoryRegion mmio_emi;
    MemoryRegion mmio_cirq;
    MemoryRegion mmio_kp;
    MemoryRegion mmio_gpt;
    MemoryRegion mmio_lcm;
    MemoryRegion mmio_pmu;

    uint16_t chip_id;
    uint32_t lcd_width;
    uint32_t lcd_height;
    char *mmio_rules_path;

    /* EMI remap register: 0 = Flash@0x0, 2/3 = PSRAM@0x0 */
    uint32_t emi_remap;

    /* CIRQ state */
    uint32_t irq_mask;
    uint32_t irq_pending;

    /* GPT / Nucleus tick timer */
    QEMUTimer *gpt_timer;
    uint32_t gpt_con;
    uint32_t gpt_count;

    /* Keypad matrix (active-low bits in KP_MEM1..KP_MEM5) */
    uint16_t kp_mem[5];
    uint16_t kp_sta;

    /* LCM RGB565 framebuffer */
    QemuConsole *con;
    uint16_t *fb_rgb565;
    uint32_t lcm_fb_addr;
    bool fb_dirty;

    /* Dynamic user MMIO override table */
    MtkMmioOverride overrides[MTK_MAX_OVERRIDES];
    int override_count;
} Mtk626xMachineState;

#define TYPE_MT626X_MACHINE MACHINE_TYPE_NAME("mt626x-common")
OBJECT_DECLARE_SIMPLE_TYPE(Mtk626xMachineState, MT626X_MACHINE)

static void mtk_cirq_update(Mtk626xMachineState *s)
{
    bool active = (s->irq_pending & ~s->irq_mask) != 0;
    qemu_set_irq(qdev_get_gpio_in(DEVICE(s->cpu), ARM_CPU_IRQ), active ? 1 : 0);
}

static void mtk_cirq_raise(Mtk626xMachineState *s, int irq)
{
    if (irq >= 0 && irq < 32) {
        s->irq_pending |= (1u << irq);
        mtk_cirq_update(s);
    }
}

/* ---------- Runtime MMIO Override Loader ---------- */

static void mtk_load_mmio_rules(Mtk626xMachineState *s)
{
    if (!s->mmio_rules_path || s->mmio_rules_path[0] == '\0') {
        return;
    }
    FILE *fp = fopen(s->mmio_rules_path, "r");
    if (!fp) {
        warn_report("[MTK-MMIO] Unable to open rules file: %s", s->mmio_rules_path);
        return;
    }
    char line[256];
    while (fgets(line, sizeof(line), fp) && s->override_count < MTK_MAX_OVERRIDES) {
        unsigned int addr = 0, val = 0;
        if (line[0] == '#' || line[0] == '\n') {
            continue;
        }
        if (sscanf(line, " 0x%x = 0x%x", &addr, &val) == 2 ||
            sscanf(line, " 0X%x = 0X%x", &addr, &val) == 2) {
            s->overrides[s->override_count].addr = addr;
            s->overrides[s->override_count].value = val;
            s->override_count++;
        }
    }
    fclose(fp);
    info_report("[MTK-MMIO] Loaded %d custom MMIO override rules", s->override_count);
}

static bool mtk_lookup_override(Mtk626xMachineState *s, uint32_t abs_addr, uint32_t *out_val)
{
    for (int i = 0; i < s->override_count; i++) {
        if (s->overrides[i].addr == abs_addr) {
            *out_val = s->overrides[i].value;
            return true;
        }
    }
    return false;
}

/* ---------- Catch-All MMIO Trap & Ready-Bit Responder ---------- */

static uint64_t mtk_catchall_read(void *opaque, hwaddr offset, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    uint32_t abs_addr = (uint32_t)(MTK_MMIO_CATCH_BASE + offset);
    uint32_t override_val = 0;

    if (mtk_lookup_override(s, abs_addr, &override_val)) {
        return override_val;
    }

    /* Auto-report locked/ready on PLL & RTC status windows so retail bootloaders proceed */
    if ((abs_addr & 0xFFFF0000u) == 0xA0170000u || (abs_addr & 0xFFFF0000u) == 0xA0710000u) {
        return 0x00000001u;
    }

    fprintf(stderr, "[MTK-MMIO] UNMAPPED READ @ 0x%08X val=0x0\n", abs_addr);
    return 0;
}

static void mtk_catchall_write(void *opaque, hwaddr offset, uint64_t val, unsigned size)
{
    uint32_t abs_addr = (uint32_t)(MTK_MMIO_CATCH_BASE + offset);
    fprintf(stderr, "[MTK-MMIO] UNMAPPED WRITE @ 0x%08X val=0x%08X\n",
            abs_addr, (uint32_t)val);
}

static const MemoryRegionOps mtk_catchall_ops = {
    .read = mtk_catchall_read,
    .write = mtk_catchall_write,
    .endianness = DEVICE_LITTLE_ENDIAN,
};

/* ---------- CONFIG Chip ID Block (0x80000000) ---------- */

static uint64_t mtk_config_read(void *opaque, hwaddr offset, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    switch (offset) {
    case 0x0000: return 0xCA00;       /* HW_VER */
    case 0x0004: return 0x0001;       /* SW_VER */
    case 0x0008: return s->chip_id;   /* HW_CODE: 0x6261 / 0x6260 / 0x6250 / 0x6225 */
    case 0x000C: return 0x8000;       /* HW_SUBCODE */
    default:     return 0;
    }
}

static void mtk_config_write(void *opaque, hwaddr offset, uint64_t val, unsigned size)
{
    (void)opaque; (void)offset; (void)val; (void)size;
}

static const MemoryRegionOps mtk_config_ops = {
    .read = mtk_config_read,
    .write = mtk_config_write,
    .endianness = DEVICE_LITTLE_ENDIAN,
};

/* ---------- EMI Remap Controller (0xA0050000) ---------- */

static uint64_t mtk_emi_read(void *opaque, hwaddr offset, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    if (offset == 0x0060) {
        return s->emi_remap;
    }
    return 0;
}

static void mtk_emi_write(void *opaque, hwaddr offset, uint64_t val, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    if (offset == 0x0060) {
        s->emi_remap = (uint32_t)val & 0x3u;
        bool ram_at_zero = (s->emi_remap >= 2);
        memory_region_set_enabled(&s->boot_alias_flash, !ram_at_zero);
        memory_region_set_enabled(&s->boot_alias_ram, ram_at_zero);
    }
}

static const MemoryRegionOps mtk_emi_ops = {
    .read = mtk_emi_read,
    .write = mtk_emi_write,
    .endianness = DEVICE_LITTLE_ENDIAN,
};

/* ---------- CIRQ Interrupt Controller (0xA0060000) ---------- */

static uint64_t mtk_cirq_read(void *opaque, hwaddr offset, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    switch (offset) {
    case 0x0000: return s->irq_mask;
    case 0x0020: return s->irq_pending;
    case 0x0040: return s->irq_pending ? __builtin_ctz(s->irq_pending) : 0x3F;
    default:     return 0;
    }
}

static void mtk_cirq_write(void *opaque, hwaddr offset, uint64_t val, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    switch (offset) {
    case 0x0000: s->irq_mask = (uint32_t)val; break;
    case 0x0008: s->irq_mask |= (uint32_t)val; break;   /* MASK_SET */
    case 0x0010: s->irq_mask &= ~(uint32_t)val; break;  /* MASK_CLR */
    case 0x0020: s->irq_pending &= ~(uint32_t)val; break; /* EOI */
    default: break;
    }
    mtk_cirq_update(s);
}

static const MemoryRegionOps mtk_cirq_ops = {
    .read = mtk_cirq_read,
    .write = mtk_cirq_write,
    .endianness = DEVICE_LITTLE_ENDIAN,
};

/* ---------- GPT / OSTimer for Nucleus PLUS Ticks (0xA00C0000) ---------- */

static void mtk_gpt_tick(void *opaque)
{
    Mtk626xMachineState *s = opaque;
    s->gpt_count++;
    if (s->gpt_con & 0x8000u) {
        mtk_cirq_raise(s, MTK_GPT_IRQ);
    }
    /* Standard Nucleus PLUS 4.615 ms GSM frame tick */
    timer_mod(s->gpt_timer, qemu_clock_get_ns(QEMU_CLOCK_VIRTUAL) + 4615000LL);
}

static uint64_t mtk_gpt_read(void *opaque, hwaddr offset, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    switch (offset) {
    case 0x0000: return s->gpt_con;
    case 0x0004: return s->gpt_count;
    default:     return s->gpt_count;
    }
}

static void mtk_gpt_write(void *opaque, hwaddr offset, uint64_t val, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    if (offset == 0x0000) {
        s->gpt_con = (uint32_t)val;
    }
}

static const MemoryRegionOps mtk_gpt_ops = {
    .read = mtk_gpt_read,
    .write = mtk_gpt_write,
    .endianness = DEVICE_LITTLE_ENDIAN,
};

/* ---------- Keypad Matrix Scanner (0xA0070000) ---------- */

static int qcode_to_mtk_bit(QKeyCode code)
{
    switch (code) {
    case Q_KEY_CODE_F1:          return 0;  /* LSK */
    case Q_KEY_CODE_F2:          return 1;  /* RSK */
    case Q_KEY_CODE_F3:          return 2;  /* CALL */
    case Q_KEY_CODE_F4:          return 3;  /* END / PWRKEY */
    case Q_KEY_CODE_UP:          return 4;
    case Q_KEY_CODE_DOWN:        return 5;
    case Q_KEY_CODE_LEFT:        return 6;
    case Q_KEY_CODE_RIGHT:       return 7;
    case Q_KEY_CODE_RET:         return 8;  /* OK */
    case Q_KEY_CODE_1:           return 9;
    case Q_KEY_CODE_2:           return 10;
    case Q_KEY_CODE_3:           return 11;
    case Q_KEY_CODE_4:           return 12;
    case Q_KEY_CODE_5:           return 13;
    case Q_KEY_CODE_6:           return 14;
    case Q_KEY_CODE_7:           return 15;
    case Q_KEY_CODE_8:           return 16;
    case Q_KEY_CODE_9:           return 17;
    case Q_KEY_CODE_KP_MULTIPLY: return 18; /* STAR */
    case Q_KEY_CODE_0:           return 19;
    case Q_KEY_CODE_F5:          return 20; /* POUND */
    case Q_KEY_CODE_PGUP:        return 21;
    case Q_KEY_CODE_PGDN:        return 22;
    case Q_KEY_CODE_HOME:        return 23;
    default:                     return -1;
    }
}

static void mtk_kp_input_event(DeviceState *dev, QemuConsole *src, InputEvent *evt)
{
    Mtk626xMachineState *s = MT626X_MACHINE(qdev_get_machine());
    if (evt->type != INPUT_EVENT_KIND_KEY) {
        return;
    }
    InputKeyEvent *key = evt->u.key.data;
    QKeyCode qcode = qemu_input_key_value_to_qcode(key->key);
    int bit = qcode_to_mtk_bit(qcode);
    if (bit < 0) {
        return;
    }
    int reg = bit / 16;
    int shift = bit % 16;
    if (key->down) {
        s->kp_mem[reg] &= (uint16_t)~(1u << shift);
        s->kp_sta = 1;
    } else {
        s->kp_mem[reg] |= (uint16_t)(1u << shift);
        s->kp_sta = 0;
    }
    mtk_cirq_raise(s, MTK_KP_IRQ);
}

static const QemuInputHandler mtk_kp_handler = {
    .name = "MediaTek MAUI Keypad Matrix",
    .mask = INPUT_EVENT_MASK_KEY,
    .event = mtk_kp_input_event,
};

static uint64_t mtk_kp_read(void *opaque, hwaddr offset, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    switch (offset) {
    case 0x0000: return s->kp_sta;
    case 0x0004: return s->kp_mem[0];
    case 0x0008: return s->kp_mem[1];
    case 0x000C: return s->kp_mem[2];
    case 0x0010: return s->kp_mem[3];
    case 0x0014: return s->kp_mem[4];
    default:     return 0xFFFF;
    }
}

static void mtk_kp_write(void *opaque, hwaddr offset, uint64_t val, unsigned size)
{
    (void)opaque; (void)offset; (void)val; (void)size;
}

static const MemoryRegionOps mtk_kp_ops = {
    .read = mtk_kp_read,
    .write = mtk_kp_write,
    .endianness = DEVICE_LITTLE_ENDIAN,
};

/* ---------- LCM RGB565 Display Controller (0xA0450000) ---------- */

static void mtk_lcm_update_display(void *opaque)
{
    Mtk626xMachineState *s = opaque;
    if (!s->fb_dirty || !s->con || !s->fb_rgb565) {
        return;
    }
    DisplaySurface *surface = qemu_console_surface(s->con);
    if (!surface) {
        return;
    }
    uint32_t *dst = (uint32_t *)surface_data(surface);
    uint32_t count = s->lcd_width * s->lcd_height;
    for (uint32_t i = 0; i < count; i++) {
        uint16_t p = s->fb_rgb565[i];
        uint8_t r = (uint8_t)(((p >> 11) & 0x1F) * 255 / 31);
        uint8_t g = (uint8_t)(((p >> 5)  & 0x3F) * 255 / 63);
        uint8_t b = (uint8_t)((p & 0x1F) * 255 / 31);
        dst[i] = rgb_to_pixel32(r, g, b);
    }
    dpy_gfx_update_full(s->con);
    s->fb_dirty = false;
}

static void mtk_lcm_invalidate_display(void *opaque)
{
    Mtk626xMachineState *s = opaque;
    s->fb_dirty = true;
}

static const GraphicHwOps mtk_lcm_gfx_ops = {
    .invalidate = mtk_lcm_invalidate_display,
    .gfx_update = mtk_lcm_update_display,
};

static uint64_t mtk_lcm_read(void *opaque, hwaddr offset, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    if (offset == 0x0000) {
        return 0; /* LCD_STA: idle / ready */
    }
    if (offset == 0x00B8) {
        return s->lcm_fb_addr;
    }
    return 0;
}

static void mtk_lcm_write(void *opaque, hwaddr offset, uint64_t val, unsigned size)
{
    Mtk626xMachineState *s = opaque;
    if (offset == 0x00B8) {
        /* Layer 0 base address in PSRAM */
        s->lcm_fb_addr = (uint32_t)val;
    } else if (offset == 0x000C && (val & 0x8000u)) {
        /* LCD_START trigger: DMA copy RGB565 framebuffer from guest PSRAM */
        if (s->lcm_fb_addr != 0 && s->fb_rgb565) {
            cpu_physical_memory_read(s->lcm_fb_addr, s->fb_rgb565,
                                     s->lcd_width * s->lcd_height * sizeof(uint16_t));
            s->fb_dirty = true;
        }
    }
}

static const MemoryRegionOps mtk_lcm_ops = {
    .read = mtk_lcm_read,
    .write = mtk_lcm_write,
    .endianness = DEVICE_LITTLE_ENDIAN,
};

/* ---------- PMU Status Stub (0xA0700000) ---------- */

static uint64_t mtk_pmu_read(void *opaque, hwaddr offset, unsigned size)
{
    (void)opaque; (void)size;
    /* Report battery good + charger present + PWRKEY debounced */
    if (offset == 0x0000 || offset == 0x0A00) {
        return 0x00000001u;
    }
    return 0;
}

static void mtk_pmu_write(void *opaque, hwaddr offset, uint64_t val, unsigned size)
{
    (void)opaque; (void)offset; (void)val; (void)size;
}

static const MemoryRegionOps mtk_pmu_ops = {
    .read = mtk_pmu_read,
    .write = mtk_pmu_write,
    .endianness = DEVICE_LITTLE_ENDIAN,
};

/* ---------- Machine Initialization ---------- */

static void mt626x_common_init(MachineState *machine, uint16_t chip_id)
{
    Mtk626xMachineState *s = MT626X_MACHINE(machine);
    MemoryRegion *sysmem = get_system_memory();

    s->chip_id = chip_id;
    if (s->lcd_width == 0)  s->lcd_width = 240;
    if (s->lcd_height == 0) s->lcd_height = 320;
    for (int i = 0; i < 5; i++) {
        s->kp_mem[i] = 0xFFFF;
    }

    mtk_load_mmio_rules(s);

    /* ARM926EJ-S (ARMv5TEJ) CPU */
    Object *cpuobj = object_new(machine->cpu_type ?: ARM_CPU_TYPE_NAME("arm926"));
    s->cpu = ARM_CPU(cpuobj);
    qdev_realize(DEVICE(s->cpu), NULL, &error_fatal);

    /* SPI NOR Flash (loaded from -drive if=pflash,format=raw,file=...) */
    DriveInfo *dinfo = drive_get(IF_PFLASH, 0, 0);
    uint64_t flash_size = 16 * 1024 * 1024;
    if (dinfo) {
        int64_t len = blk_getlength(blk_by_legacy_dinfo(dinfo));
        if (len > 0) {
            flash_size = (uint64_t)len;
        }
    }
    memory_region_init_ram(&s->flash_mem, OBJECT(s), "mtk.nor_flash", flash_size, &error_fatal);
    if (dinfo) {
        BlockBackend *blk = blk_by_legacy_dinfo(dinfo);
        void *host = memory_region_get_ram_ptr(&s->flash_mem);
        blk_pread(blk, 0, flash_size, host, 0);
    }

    /* PSRAM (0x00000000 after EMI remap, permanently visible at 0x00000000/0x10000000) */
    memory_region_init_ram(&s->ram_mem, OBJECT(s), "mtk.psram", machine->ram_size, &error_fatal);
    memory_region_add_subregion(sysmem, 0x10000000ULL, &s->flash_mem);

    /* Remappable region at 0x00000000: defaults to Flash boot, swaps to PSRAM on EMI remap */
    memory_region_init_alias(&s->boot_alias_flash, OBJECT(s), "mtk.boot.flash",
                             &s->flash_mem, 0, MIN(flash_size, 0x08000000ULL));
    memory_region_init_alias(&s->boot_alias_ram, OBJECT(s), "mtk.boot.ram",
                             &s->ram_mem, 0, machine->ram_size);
    memory_region_add_subregion(sysmem, 0x00000000ULL, &s->boot_alias_flash);
    memory_region_add_subregion(sysmem, 0x00000000ULL, &s->boot_alias_ram);
    memory_region_set_enabled(&s->boot_alias_ram, false);

    /* Optional real MediaTek BootROM image via -bios */
    if (machine->firmware) {
        load_image_targphys(machine->firmware, 0x00000000ULL, 64 * 1024);
    }

    /* On-chip TCM / IRAM */
    memory_region_init_ram(&s->iram_mem, OBJECT(s), "mtk.iram", MTK_IRAM_SIZE, &error_fatal);
    memory_region_add_subregion(sysmem, MTK_IRAM_BASE, &s->iram_mem);

    /* Catch-all MMIO region (lowest priority) */
    memory_region_init_io(&s->mmio_catchall, OBJECT(s), &mtk_catchall_ops, s,
                          "mtk.mmio_catchall", MTK_MMIO_CATCH_SIZE);
    memory_region_add_subregion_overlap(sysmem, MTK_MMIO_CATCH_BASE, &s->mmio_catchall, -10);

    /* Core Peripherals (higher priority overlays) */
    memory_region_init_io(&s->mmio_config, OBJECT(s), &mtk_config_ops, s, "mtk.config", 0x1000);
    memory_region_add_subregion_overlap(sysmem, MTK_CONFIG_BASE, &s->mmio_config, 1);

    memory_region_init_io(&s->mmio_emi, OBJECT(s), &mtk_emi_ops, s, "mtk.emi", 0x1000);
    memory_region_add_subregion_overlap(sysmem, MTK_EMI_BASE, &s->mmio_emi, 1);

    memory_region_init_io(&s->mmio_cirq, OBJECT(s), &mtk_cirq_ops, s, "mtk.cirq", 0x1000);
    memory_region_add_subregion_overlap(sysmem, MTK_CIRQ_BASE, &s->mmio_cirq, 1);

    memory_region_init_io(&s->mmio_kp, OBJECT(s), &mtk_kp_ops, s, "mtk.kp", 0x1000);
    memory_region_add_subregion_overlap(sysmem, MTK_KP_BASE, &s->mmio_kp, 1);

    memory_region_init_io(&s->mmio_gpt, OBJECT(s), &mtk_gpt_ops, s, "mtk.gpt", 0x1000);
    memory_region_add_subregion_overlap(sysmem, MTK_GPT_BASE, &s->mmio_gpt, 1);

    memory_region_init_io(&s->mmio_lcm, OBJECT(s), &mtk_lcm_ops, s, "mtk.lcm", 0x1000);
    memory_region_add_subregion_overlap(sysmem, MTK_LCM_BASE, &s->mmio_lcm, 1);

    memory_region_init_io(&s->mmio_pmu, OBJECT(s), &mtk_pmu_ops, s, "mtk.pmu", 0x1000);
    memory_region_add_subregion_overlap(sysmem, MTK_PMU_BASE, &s->mmio_pmu, 1);

    /* UART1 (16550-compatible) connected to -serial unix:uart1.sock */
    serial_mm_init(sysmem, MTK_UART1_BASE, 2,
                   qdev_get_gpio_in(DEVICE(s->cpu), ARM_CPU_IRQ),
                   115200, serial_hd(0), DEVICE_LITTLE_ENDIAN);

    /* LCM Display Surface (streamed over -vnc unix:vnc.sock) */
    s->fb_rgb565 = g_new0(uint16_t, s->lcd_width * s->lcd_height);
    s->con = graphic_console_init(NULL, 0, &mtk_lcm_gfx_ops, s);
    qemu_console_resize(s->con, s->lcd_width, s->lcd_height);
    s->fb_dirty = true;

    /* Keypad input handler & Nucleus PLUS tick timer */
    qemu_input_handler_register(NULL, &mtk_kp_handler);
    s->gpt_timer = timer_new_ns(QEMU_CLOCK_VIRTUAL, mtk_gpt_tick, s);
    timer_mod(s->gpt_timer, qemu_clock_get_ns(QEMU_CLOCK_VIRTUAL) + 4615000LL);
}

static void mt6261_init(MachineState *m) { mt626x_common_init(m, 0x6261); }
static void mt6260_init(MachineState *m) { mt626x_common_init(m, 0x6260); }
static void mt6250_init(MachineState *m) { mt626x_common_init(m, 0x6250); }
static void mt6225_init(MachineState *m) { mt626x_common_init(m, 0x6225); }

/* ---------- Machine Properties (lcd-width, lcd-height, mmio-rules) ---------- */

static void prop_get_lcd_width(Object *obj, Visitor *v, const char *name, void *opaque, Error **errp)
{
    Mtk626xMachineState *s = MT626X_MACHINE(obj);
    visit_type_uint32(v, name, &s->lcd_width, errp);
}

static void prop_set_lcd_width(Object *obj, Visitor *v, const char *name, void *opaque, Error **errp)
{
    Mtk626xMachineState *s = MT626X_MACHINE(obj);
    visit_type_uint32(v, name, &s->lcd_width, errp);
}

static void prop_get_lcd_height(Object *obj, Visitor *v, const char *name, void *opaque, Error **errp)
{
    Mtk626xMachineState *s = MT626X_MACHINE(obj);
    visit_type_uint32(v, name, &s->lcd_height, errp);
}

static void prop_set_lcd_height(Object *obj, Visitor *v, const char *name, void *opaque, Error **errp)
{
    Mtk626xMachineState *s = MT626X_MACHINE(obj);
    visit_type_uint32(v, name, &s->lcd_height, errp);
}

static char *prop_get_mmio_rules(Object *obj, Error **errp)
{
    Mtk626xMachineState *s = MT626X_MACHINE(obj);
    return g_strdup(s->mmio_rules_path ? s->mmio_rules_path : "");
}

static void prop_set_mmio_rules(Object *obj, const char *value, Error **errp)
{
    Mtk626xMachineState *s = MT626X_MACHINE(obj);
    g_free(s->mmio_rules_path);
    s->mmio_rules_path = g_strdup(value);
}

static void mt626x_common_class_init(ObjectClass *oc, void *data)
{
    MachineClass *mc = MACHINE_CLASS(oc);
    mc->default_cpu_type = ARM_CPU_TYPE_NAME("arm926");
    mc->default_ram_size = 4 * 1024 * 1024;
    mc->max_cpus = 1;

    object_class_property_add(oc, "lcd-width", "uint32", prop_get_lcd_width, prop_set_lcd_width, NULL, NULL);
    object_class_property_add(oc, "lcd-height", "uint32", prop_get_lcd_height, prop_set_lcd_height, NULL, NULL);
    object_class_property_add_str(oc, "mmio-rules", prop_get_mmio_rules, prop_set_mmio_rules);
}

static void mt6261_class_init(ObjectClass *oc, void *data)
{
    MachineClass *mc = MACHINE_CLASS(oc);
    mc->desc = "MediaTek MT6261 (MAUI 11C / Nucleus PLUS)";
    mc->init = mt6261_init;
}

static void mt6260_class_init(ObjectClass *oc, void *data)
{
    MachineClass *mc = MACHINE_CLASS(oc);
    mc->desc = "MediaTek MT6260 Fernvale (MAUI 11B / Nucleus PLUS)";
    mc->init = mt6260_init;
    mc->default_ram_size = 8 * 1024 * 1024;
}

static void mt6250_class_init(ObjectClass *oc, void *data)
{
    MachineClass *mc = MACHINE_CLASS(oc);
    mc->desc = "MediaTek MT6250 (MAUI 11B)";
    mc->init = mt6250_init;
}

static void mt6225_class_init(ObjectClass *oc, void *data)
{
    MachineClass *mc = MACHINE_CLASS(oc);
    mc->desc = "MediaTek MT6225 (Legacy MAUI GSM/GPRS)";
    mc->init = mt6225_init;
    mc->default_ram_size = 8 * 1024 * 1024;
}

static const TypeInfo mt626x_machine_types[] = {
    {
        .name = TYPE_MT626X_MACHINE,
        .parent = TYPE_MACHINE,
        .abstract = true,
        .instance_size = sizeof(Mtk626xMachineState),
        .class_init = mt626x_common_class_init,
    },
    {
        .name = MACHINE_TYPE_NAME("mt6261"),
        .parent = TYPE_MT626X_MACHINE,
        .class_init = mt6261_class_init,
    },
    {
        .name = MACHINE_TYPE_NAME("mt6260"),
        .parent = TYPE_MT626X_MACHINE,
        .class_init = mt6260_class_init,
    },
    {
        .name = MACHINE_TYPE_NAME("mt6250"),
        .parent = TYPE_MT626X_MACHINE,
        .class_init = mt6250_class_init,
    },
    {
        .name = MACHINE_TYPE_NAME("mt6225"),
        .parent = TYPE_MT626X_MACHINE,
        .class_init = mt6225_class_init,
    },
};

DEFINE_TYPES(mt626x_machine_types)
