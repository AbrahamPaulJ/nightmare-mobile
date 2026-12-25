"""stub.py <tree>: for the parity run only, never in the series: MOSS-Image's text comes from the file NM_TEST_CONTEXT (f32, 4096 a token),
so the 9B text encoder is not needed on a CI machine."""
import sys
p = sys.argv[1] + '/src/pipeline/model_builders.cpp'; s = open(p).read()
a = """        } else if (version == VERSION_MOSS_IMAGE) {
            result.conditioner = std::make_shared<LLMEmbedder>("""
assert s.count(a) == 1
s = s.replace(a, """        } else if (version == VERSION_MOSS_IMAGE) {
            struct FileText : public Conditioner {
                SDCondition get_learned_condition(int, const ConditionerParams&) override {
                    FILE* f = fopen(getenv("NM_TEST_CONTEXT"), "rb");
                    fseek(f, 0, SEEK_END);
                    const int64_t n = ftell(f) / 4 / 4096;
                    rewind(f);
                    sd::Tensor<float> t(std::vector<int64_t>{4096, n});
                    GGML_ASSERT(fread(t.data(), 4, 4096 * n, f) == size_t(4096 * n));
                    fclose(f);
                    return SDCondition(std::move(t), {}, {});
                }
                void get_param_tensors(std::map<std::string, ggml_tensor*>&) override {}
                void set_flash_attention_enabled(bool) override {}
            };
            result.conditioner = std::make_shared<FileText>();
            if (getenv("NM_TEST_CONTEXT") == nullptr) result.conditioner = std::make_shared<LLMEmbedder>(""")
open(p, 'w').write(s)
