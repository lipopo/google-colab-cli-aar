// The Android linker initializes Bionic before dispatching to this PIE.
// Read argc/argv from the initial stack, then exit_group(Py_BytesMain(...)).
.text
.global _start
_start:
#if defined(__aarch64__)
    ldr x0, [sp]
    add x1, sp, #8
    bl Py_BytesMain
    mov x8, #94
    svc #0
#elif defined(__arm__)
    ldr r0, [sp]
    add r1, sp, #4
    bl Py_BytesMain
    mov r7, #248
    svc #0
#elif defined(__x86_64__)
    mov (%rsp), %edi
    lea 8(%rsp), %rsi
    and $-16, %rsp
    call Py_BytesMain@PLT
    mov %eax, %edi
    mov $231, %eax
    syscall
#elif defined(__i386__)
    mov (%esp), %ecx
    lea 4(%esp), %edx
    call 1f
1:  pop %ebx
    addl $_GLOBAL_OFFSET_TABLE_+(.-1b), %ebx
    and $-16, %esp
    sub $8, %esp
    push %edx
    push %ecx
    call Py_BytesMain@PLT
    mov %eax, %ebx
    mov $252, %eax
    int $0x80
#else
#error Unsupported Android ABI
#endif
