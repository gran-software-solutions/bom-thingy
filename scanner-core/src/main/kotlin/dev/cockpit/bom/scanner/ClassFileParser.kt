package dev.cockpit.bom.scanner

import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.signature.SignatureReader
import org.objectweb.asm.signature.SignatureVisitor

data class ParsedClass(
    val symbol: ClassSymbol,
    val references: Set<String>,
)

/**
 * Parses a single .class file: extracts its symbol (name, kind, hierarchy)
 * and the set of external types it references (supertypes, field/method
 * descriptors, annotations, generic signatures). Method bodies are skipped.
 */
object ClassFileParser {

    fun parse(bytes: ByteArray): ParsedClass? {
        val reader = ClassReader(bytes)
        if (reader.access and Opcodes.ACC_MODULE != 0) return null

        val collector = Collector()
        reader.accept(collector, ClassReader.SKIP_CODE or ClassReader.SKIP_FRAMES)
        val symbol = collector.build()
        return ParsedClass(symbol, collector.refs.filter { it != symbol.fqn }.toSet())
    }

    private class Collector : ClassVisitor(Opcodes.ASM9) {
        var access = 0
        var fqn = ""
        var superType: String? = null
        val interfaces = mutableListOf<String>()
        val refs = mutableSetOf<String>()

        fun build(): ClassSymbol {
            val dot = fqn.substringBeforeLast('/', "")
            val simple = fqn.substringAfterLast('/')
            return ClassSymbol(
                fqn = fqn.replace('/', '.'),
                packageName = dot.replace('/', '.'),
                simpleName = simple.substringAfterLast('$'),
                kind = kindOf(access),
                superType = superType?.replace('/', '.'),
                interfaces = interfaces.map { it.replace('/', '.') },
            )
        }

        override fun visit(version: Int, access: Int, name: String, signature: String?, superName: String?, interfaces: Array<out String>?) {
            this.access = access
            this.fqn = name
            this.superType = superName
            this.interfaces += interfaces.orEmpty()
            superName?.let { addInternal(it) }
            interfaces?.forEach(::addInternal)
            if (signature != null) SignatureReader(signature).accept(SigCollector(refs))
        }

        override fun visitField(access: Int, name: String, descriptor: String, signature: String?, value: Any?): FieldVisitor? {
            addDescriptor(descriptor)
            if (signature != null) SignatureReader(signature).accept(SigCollector(refs))
            return null
        }

        override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor? {
            Type.getReturnType(descriptor)?.let { addType(it) }
            Type.getArgumentTypes(descriptor)?.forEach { addType(it) }
            exceptions?.forEach { addInternal(it) }
            if (signature != null) SignatureReader(signature).accept(SigCollector(refs))
            return null
        }

        override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? {
            addDescriptor(descriptor)
            return null
        }

        private fun addInternal(internalName: String) {
            refs.add(internalName.replace('/', '.'))
        }

        private fun addDescriptor(desc: String) = addType(Type.getType(desc))

        private fun addType(t: Type) {
            when (t.sort) {
                Type.OBJECT -> addInternal(t.internalName)
                Type.ARRAY -> addType(t.elementType)
                else -> {}
            }
        }

        private fun kindOf(access: Int): SymbolKind = when {
            access and Opcodes.ACC_ANNOTATION != 0 -> SymbolKind.ANNOTATION
            access and Opcodes.ACC_ENUM != 0 -> SymbolKind.ENUM
            access and Opcodes.ACC_RECORD != 0 -> SymbolKind.RECORD
            access and Opcodes.ACC_INTERFACE != 0 -> SymbolKind.INTERFACE
            else -> SymbolKind.CLASS
        }
    }

    /** Collects type references from generic signatures (e.g. Map<String, GuavaThing>). */
    private class SigCollector(private val out: MutableSet<String>) : SignatureVisitor(Opcodes.ASM9) {
        private var current: String? = null

        override fun visitClassType(internalName: String) {
            current = internalName
            out.add(internalName.replace('/', '.'))
        }

        override fun visitInnerClassType(name: String) {
            current = current?.plus("$name")
            current?.let { out.add(it.replace('/', '.')) }
        }

        override fun visitTypeVariable(name: String) {}
        override fun visitBaseType(descriptor: Char) {}

        override fun visitArrayType(): SignatureVisitor = this
        override fun visitSuperclass(): SignatureVisitor = this
        override fun visitInterface(): SignatureVisitor = this
        override fun visitParameterType(): SignatureVisitor = this
        override fun visitReturnType(): SignatureVisitor = this
        override fun visitExceptionType(): SignatureVisitor = this
    }
}
