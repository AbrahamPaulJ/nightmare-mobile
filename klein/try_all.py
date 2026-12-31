# try_all.py <ggml-opencl.cpp>: for this check only. Writes each program's name to a file before it is built (a driver that crashes leaves it there), and puts empty
# kernels of the same names in the place of a program that does not build, so that every one of them is named and not only the first.
import sys
p = sys.argv[1]; s = open(p, encoding='utf8').read()
a = "    cl_program p = build_program_from_source_ex(ctx, dev, program_buffer, compile_opts, /*fatal=*/true);\n"
assert s.count(a) == 1
s = s.replace(a, r'''    static int nm_n = 0; ++nm_n;
    std::vector<std::string> names; std::string only; { const size_t o = compile_opts.find("-DGGML_CL_ONLY="); if (o != std::string::npos) only = " (kernel " + compile_opts.substr(o + 15) + " of it)"; }
    { std::string src(program_buffer); size_t at = 0;
      while ((at = src.find("kernel", at)) != std::string::npos) {
          size_t i = at + 6; at = i; if (i >= src.size() || !isspace((unsigned char) src[i])) continue;
          while (i < src.size() && isspace((unsigned char) src[i])) ++i;
          if (src.compare(i, 4, "void") != 0) continue;
          i += 4; while (i < src.size() && isspace((unsigned char) src[i])) ++i;
          size_t e = i; while (e < src.size() && (isalnum((unsigned char) src[e]) || src[e] == '_')) ++e;
          if (e > i && e < src.size() && src[e] == '(') names.push_back(src.substr(i, e - i));
      } }
    const std::string nm_name = std::to_string(nm_n) + ", " + (names.empty() ? std::string("no name found") : names[0]) + only;
    if (FILE * f = fopen("program.txt", "w")) { fprintf(f, "%s\n", nm_name.c_str()); fclose(f); }
    cl_program p = build_program_from_source_ex(ctx, dev, program_buffer, compile_opts, /*fatal=*/false);
    if (p == nullptr) {
        printf("DOES NOT BUILD: program %s\n", nm_name.c_str());
        std::string stub; for (auto & n : names) stub += "kernel void " + n + "(global float * a) { a[0] = 0; }\n";
        p = build_program_from_source_ex(ctx, dev, stub.c_str(), "-cl-std=CL2.0", /*fatal=*/true);
    }
    if (FILE * f = fopen("program.txt", "w")) { fprintf(f, "after %s\n", nm_name.c_str()); fclose(f); }
''')
open(p, 'w', encoding='utf8').write(s)
