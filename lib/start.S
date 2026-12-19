// Android's dynamic linker has initialized Bionic. Pass argc/argv to CPython.
.global _start
_start:
    ldr x0, [sp]
    add x1, sp, #8
    bl Py_BytesMain
    mov x8, #94
    svc #0
