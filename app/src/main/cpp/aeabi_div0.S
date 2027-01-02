@ ARM EABI division helpers with 2012-era (libgcc / old bionic) semantics: division by zero
@ returns 0 instead of raising SIGFPE. Flash Player divides by zero in its renderer and was
@ built for platforms where that was harmless; modern Android aborts the process instead.
@ Non-zero divisors tail-call the real compiler-rt implementations.
    .syntax unified
    .arm
    .text

    .global fh_aeabi_uldivmod
    .type fh_aeabi_uldivmod, %function
fh_aeabi_uldivmod:              @ (u64 n = r0:r1, u64 d = r2:r3) -> q r0:r1, r r2:r3
    orrs    ip, r2, r3
    beq     1f
    b       __aeabi_uldivmod
1:  mov     r0, #0
    mov     r1, #0
    mov     r2, #0
    mov     r3, #0
    bx      lr

    .global fh_aeabi_ldivmod
    .type fh_aeabi_ldivmod, %function
fh_aeabi_ldivmod:
    orrs    ip, r2, r3
    beq     1f
    b       __aeabi_ldivmod
1:  mov     r0, #0
    mov     r1, #0
    mov     r2, #0
    mov     r3, #0
    bx      lr

    .global fh_aeabi_uidiv
    .type fh_aeabi_uidiv, %function
fh_aeabi_uidiv:                 @ (u32 n = r0, u32 d = r1) -> q r0
    cmp     r1, #0
    beq     1f
    b       __aeabi_uidiv
1:  mov     r0, #0
    bx      lr

    .global fh_aeabi_uidivmod
    .type fh_aeabi_uidivmod, %function
fh_aeabi_uidivmod:              @ -> q r0, r r1
    cmp     r1, #0
    beq     1f
    b       __aeabi_uidivmod
1:  mov     r0, #0
    mov     r1, #0
    bx      lr

    .global fh_aeabi_idiv
    .type fh_aeabi_idiv, %function
fh_aeabi_idiv:
    cmp     r1, #0
    beq     1f
    b       __aeabi_idiv
1:  mov     r0, #0
    bx      lr

    .global fh_aeabi_idivmod
    .type fh_aeabi_idivmod, %function
fh_aeabi_idivmod:
    cmp     r1, #0
    beq     1f
    b       __aeabi_idivmod
1:  mov     r0, #0
    mov     r1, #0
    bx      lr

    .section .note.GNU-stack,"",%progbits
