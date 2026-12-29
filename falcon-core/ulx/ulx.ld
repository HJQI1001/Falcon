/* 注：lld 不支持 INSERT AFTER，实际构建不再使用本文件，边界符号见 tramp_bounds.S。 */
/* Falcon ULX 链接脚本：在默认脚本基础上收集 flc_tramp 段，生成 __start_flc_tramp / __stop_flc_tramp。
 * 过滤器按 [__start_flc_tramp, __stop_flc_tramp) 放行引擎自己发出的 svc。 */
INSERT AFTER .text;

SECTIONS
{
  flc_tramp :
  {
    __start_flc_tramp = .;
    KEEP(*(.text.flc_tramp))
    KEEP(*(flc_tramp))
    . = ALIGN(4);
    __stop_flc_tramp = .;
  }
}
