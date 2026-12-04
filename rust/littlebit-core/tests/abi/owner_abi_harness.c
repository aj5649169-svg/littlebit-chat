/*
 * Runtime harness for the lb_owner_* C ABI. It links the real staticlib built
 * from this crate and executes the exported symbols in a separate process, so
 * the result is an execution proof, not only a symbol-table check.
 *
 * Contract (rust/littlebit-core/src/ffi.rs):
 *   lb_owner_acquire  -> 0 = granted, 1 = busy, -1 = null handle/pointer
 *   lb_owner_release / begin_use / end_use / owns -> 1 = yes, 0 = refused
 *                        (a null handle reports 0)
 *   lb_owner_state    -> 0 ok, -1 null; fills LbOwnerState
 *   lb_owner_reset    -> 0 ok, -1 null
 */
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

typedef struct LbOwner LbOwner;
typedef struct {
    uint32_t has_holder;
    uint32_t holder_engine;
    uint32_t uses;
    uint32_t last_denied;
} LbOwnerState;

LbOwner *lb_owner_new(void);
void lb_owner_free(LbOwner *handle);
int32_t lb_owner_acquire(LbOwner *h, uint32_t engine, const uint8_t *tok, size_t len);
int32_t lb_owner_release(LbOwner *h, uint32_t engine, const uint8_t *tok, size_t len);
int32_t lb_owner_begin_use(LbOwner *h, uint32_t engine, const uint8_t *tok, size_t len);
int32_t lb_owner_end_use(LbOwner *h, uint32_t engine, const uint8_t *tok, size_t len);
int32_t lb_owner_owns(LbOwner *h, uint32_t engine, const uint8_t *tok, size_t len);
int32_t lb_owner_state(LbOwner *h, LbOwnerState *out);
int32_t lb_owner_reset(LbOwner *h);

#define OWNER_GRANTED 0
#define OWNER_BUSY 1
#define ERR_NULL_POINTER (-1)

static int failures = 0;

#define CHECK(cond, label)                                                  \
    do {                                                                    \
        if (cond) {                                                         \
            printf("PASS %s\n", label);                                     \
        } else {                                                            \
            printf("FAIL %s (line %d)\n", label, __LINE__);                 \
            failures++;                                                     \
        }                                                                   \
    } while (0)

#define TOK(s) ((const uint8_t *)(s)), strlen(s)

int main(void) {
    const uint32_t LLM = 0, IMAGE = 1, VISION = 2;
    LbOwner *h = lb_owner_new();
    CHECK(h != NULL, "new owner handle is non-null");

    CHECK(lb_owner_acquire(h, LLM, TOK("chat-1")) == OWNER_GRANTED, "first acquire is granted");
    CHECK(lb_owner_acquire(h, IMAGE, TOK("image-1")) == OWNER_BUSY, "second engine is refused while LLM holds");
    CHECK(lb_owner_acquire(h, LLM, TOK("chat-1")) == OWNER_GRANTED, "same token re-acquires without stealing");

    CHECK(lb_owner_begin_use(h, IMAGE, TOK("image-1")) == 0, "begin_use by non-owner is refused");
    CHECK(lb_owner_begin_use(h, LLM, TOK("chat-1")) == 1, "owner begin_use is granted");
    CHECK(lb_owner_release(h, LLM, TOK("chat-1")) == 0, "release is refused while native use is open");
    CHECK(lb_owner_owns(h, LLM, TOK("chat-1")) == 1, "owner keeps the lease during an open use");
    CHECK(lb_owner_end_use(h, LLM, TOK("chat-1")) == 1, "end_use closes the open use");
    CHECK(lb_owner_release(h, LLM, TOK("chat-1")) == 1, "deferred release succeeds after end_use");

    LbOwnerState st = {1, 1, 1, 1};
    CHECK(lb_owner_state(h, &st) == 0, "state read succeeds");
    CHECK(st.has_holder == 0 && st.uses == 0, "state is idle after release");

    CHECK(lb_owner_acquire(h, IMAGE, TOK("image-1")) == OWNER_GRANTED, "image is granted once LLM released");
    CHECK(lb_owner_release(h, LLM, TOK("chat-1")) == 0, "stale-engine release is refused");
    CHECK(lb_owner_owns(h, IMAGE, TOK("image-1")) == 1, "image still owns after the stale release");
    CHECK(lb_owner_release(h, IMAGE, TOK("stale-token")) == 0, "stale token cannot release the new owner");
    CHECK(lb_owner_owns(h, IMAGE, TOK("image-1")) == 1, "image still owns after the stale token");

    CHECK(lb_owner_reset(h) == 0, "reset succeeds");
    CHECK(lb_owner_owns(h, IMAGE, TOK("image-1")) == 0, "reset clears ownership");
    CHECK(lb_owner_acquire(h, VISION, TOK("vision-1")) == OWNER_GRANTED, "vision is granted after reset");
    lb_owner_free(h);

    CHECK(lb_owner_acquire(NULL, LLM, TOK("x")) == ERR_NULL_POINTER, "null handle acquire returns -1");
    CHECK(lb_owner_release(NULL, LLM, TOK("x")) == 0, "null handle release is refused");
    CHECK(lb_owner_state(NULL, &st) == ERR_NULL_POINTER, "null handle state returns -1");
    CHECK(lb_owner_reset(NULL) == ERR_NULL_POINTER, "null handle reset returns -1");
    lb_owner_free(NULL);
    CHECK(1, "free(NULL) is a no-op");

    printf("%s: %d failure(s)\n", failures ? "FAILED" : "ALL PASSED", failures);
    return failures ? 1 : 0;
}
