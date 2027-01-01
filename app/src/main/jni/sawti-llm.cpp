// sawti-llm: a tiny prompt->completion engine for Sawti (offline Arabic phone agent).
// Speaks a simple line protocol on stdin/stdout so a Java app can drive it as a child process.
//
//   in : prompt lines, terminated by a line containing exactly "###PROMPT_END"
//   out: generated text, then a line containing exactly "###DONE"
//   in : a line containing exactly "###QUIT" ends the process
//
// Prompt text is sent already chat-formatted by the caller, so this program stays
// model-agnostic and does not need to know chat templates.

#include "llama.h"

#include <cstdio>
#include <cstring>
#include <cstdlib>
#include <clocale>
#include <string>
#include <vector>

static const char * K_PROMPT_END = "###PROMPT_END";
static const char * K_DONE       = "###DONE";
static const char * K_QUIT       = "###QUIT";

static void silent_log(enum ggml_log_level level, const char * text, void * user_data) {
    (void) level; (void) text; (void) user_data;
}

static void usage(const char * argv0) {
    fprintf(stderr,
            "usage: %s -m model.gguf [-c n_ctx] [-t threads] [-n max_tokens]\n"
            "       reads a prompt from stdin until a line '###PROMPT_END', writes\n"
            "       the completion to stdout followed by a line '###DONE'\n",
            argv0);
}

static bool read_until_marker(std::string & out, const char * marker) {
    out.clear();
    std::string line;
    int c;
    for (;;) {
        line.clear();
        c = getchar();
        if (c == EOF) {
            return false;
        }
        while (c != EOF && c != '\n') {
            line.push_back((char) c);
            c = getchar();
        }
        if (line == marker) {
            return true;
        }
        if (!out.empty()) {
            out.push_back('\n');
        }
        out += line;
        if (c == EOF) {
            return false;
        }
    }
}

int main(int argc, char ** argv) {
    std::setlocale(LC_NUMERIC, "C");

    std::string model_path;
    int n_ctx     = 2048;
    int n_threads = 3;
    int n_predict = 192;

    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "-m") == 0 && i + 1 < argc) {
            model_path = argv[++i];
        } else if (strcmp(argv[i], "-c") == 0 && i + 1 < argc) {
            n_ctx = atoi(argv[++i]);
        } else if (strcmp(argv[i], "-t") == 0 && i + 1 < argc) {
            n_threads = atoi(argv[++i]);
        } else if (strcmp(argv[i], "-n") == 0 && i + 1 < argc) {
            n_predict = atoi(argv[++i]);
        } else {
            usage(argv[0]);
            return 1;
        }
    }
    if (model_path.empty()) {
        usage(argv[0]);
        return 1;
    }

    if (getenv("SAWTI_PERF") == nullptr) { llama_log_set(silent_log, nullptr); }
    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    mparams.load_mode    = LLAMA_LOAD_MODE_MMAP;

    llama_model * model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (model == nullptr) {
        fprintf(stderr, "sawti-llm: cannot load model %s\n", model_path.c_str());
        return 2;
    }
    const llama_vocab * vocab = llama_model_get_vocab(model);

    fprintf(stderr, "sawti-llm: ready (%d threads, ctx %d)\n", n_threads, n_ctx);
    fflush(stderr);

    std::string prompt;
    for (;;) {
        if (!read_until_marker(prompt, K_PROMPT_END)) {
            break;
        }
        if (prompt == K_QUIT) {
            break;
        }

        // fresh context per request: no state leaks between commands
        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx     = n_ctx;
        cparams.n_batch   = (uint32_t) n_ctx;
        cparams.n_ubatch  = 512;
        cparams.n_threads = n_threads;
        cparams.n_threads_batch = n_threads;
        cparams.no_perf   = getenv("SAWTI_PERF") == nullptr;
        // Flash Attention is far slower on CPU in this llama.cpp build (~40x on x86): keep it off.
        cparams.flash_attn_type = getenv("SAWTI_FA") ? LLAMA_FLASH_ATTN_TYPE_ENABLED : LLAMA_FLASH_ATTN_TYPE_DISABLED;
        if (getenv("SAWTI_UB")) cparams.n_ubatch = (uint32_t) atoi(getenv("SAWTI_UB"));

        llama_context * ctx = llama_init_from_model(model, cparams);
        if (ctx == nullptr) {
            printf("\n%s\n", K_DONE);
            fflush(stdout);
            fprintf(stderr, "sawti-llm: context init failed\n");
            continue;
        }

        const int n_prompt = -llama_tokenize(vocab, prompt.c_str(), prompt.size(), nullptr, 0, true, true);
        std::vector<llama_token> tokens(n_prompt);
        if (n_prompt <= 0 || llama_tokenize(vocab, prompt.c_str(), prompt.size(), tokens.data(), tokens.size(), true, true) < 0) {
            printf("\n%s\n", K_DONE);
            fflush(stdout);
            llama_free(ctx);
            continue;
        }
        // the whole prompt has to fit in one logical batch
        if (n_prompt + 8 >= n_ctx) {
            printf("\n%s\n", K_DONE);
            fflush(stdout);
            fprintf(stderr, "sawti-llm: prompt too long (%d tokens)\n", n_prompt);
            llama_free(ctx);
            continue;
        }

        auto sparams = llama_sampler_chain_default_params();
        sparams.no_perf = true;
        llama_sampler * smpl = llama_sampler_chain_init(sparams);
        // a small amount of sampling beats pure greedy here: greedy loops on short Arabic answers
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.0f));
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
                llama_vocab_n_tokens(vocab), 64, 1.1f, 0.0f, 0.0f));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

        llama_batch_ext * batch = llama_batch_ext_init(ctx);

        llama_batch_ext_clear(batch);
        for (int32_t i = 0; i < n_prompt; ++i) {
            const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
            const llama_pos pos = i;
            llama_batch_ext_set_pos(batch, idx, &pos);
        }
        llama_batch_ext_set_output_logits(batch, n_prompt - 1, true);

        const int64_t t_start = ggml_time_us();
        int n_decode = 0;
        int n_tokens = n_prompt;

        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            printf("\n%s\n", K_DONE);
            fflush(stdout);
            llama_batch_ext_free(batch);
            llama_sampler_free(smpl);
            llama_free(ctx);
            continue;
        }

        for (int n_pos = n_prompt; n_pos < n_ctx - 1 && n_decode < n_predict; ) {
            const llama_token id = llama_sampler_sample(smpl, ctx, -1);
            if (llama_vocab_is_eog(vocab, id)) {
                break;
            }
            char buf[256];
            const int n = llama_token_to_piece(vocab, id, buf, sizeof(buf), 0, true);
            if (n < 0) {
                break;
            }
            std::string piece(buf, n);
            if (piece.find("<|im_end|>") != std::string::npos ||
                piece.find("<|im_start|>") != std::string::npos) {
                break;
            }
            fwrite(piece.data(), 1, piece.size(), stdout);
            fflush(stdout);

            llama_batch_ext_clear(batch);
            const int32_t idx = llama_batch_ext_add_token(batch, 0, id);
            const llama_pos pos = n_pos;
            llama_batch_ext_set_pos(batch, idx, &pos);
            llama_batch_ext_set_output_logits(batch, 0, true);
            n_tokens = 1;
            n_pos += 1;
            n_decode += 1;

            if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                break;
            }
        }

        if (getenv("SAWTI_PERF")) llama_perf_context_print(ctx);
        const int64_t t_end = ggml_time_us();
        fprintf(stderr, "sawti-llm: prompt %d tok, out %d tok, %.2f t/s\n",
                n_prompt, n_decode, n_decode * 1000000.0 / (double) (t_end - t_start + 1));

        printf("\n%s\n", K_DONE);
        fflush(stdout);

        llama_batch_ext_free(batch);
        llama_sampler_free(smpl);
        llama_free(ctx);
    }

    llama_model_free(model);
    llama_backend_free();
    return 0;
}
