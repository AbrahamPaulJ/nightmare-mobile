// names <file>: every line is a tensor's name; prints it as the engine calls it in a Lumina 2 model (dit/320).
#include <fstream>
#include <iostream>
#include <string>
#include "model.h"
#include "name_conversion.h"
int main(int, char** v) {
    std::ifstream f(v[1]);
    for (std::string l; std::getline(f, l);) std::cout << convert_tensor_name(l, VERSION_LUMINA2) << "\n";
}
