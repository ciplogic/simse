package xml

// The XmlNode surface (specs/xml-node.md): the recursive parse/debug tree a program builds.
// `Attribute` and `XmlNode` are *generated* from these declarations (specs/attributes.md), like
// the compiler's `AstXmlNode`; to use them, `import xml` + name the module (specs/modules.md).

// An attribute/element name paired with its `Str` value.
data class Attribute(var name: Str, var value: Str)

// `Children` is a ref-counted `Array<XmlNode>` (child count first): the reference breaks the
// recursion so the type is finite; a childless node points at the shared empty array
// (specs/built-in-types.md, specs/xml-node.md).
data class XmlNode(var name: Str, var attributes: List<Attribute>, var Children: Array<XmlNode>)
